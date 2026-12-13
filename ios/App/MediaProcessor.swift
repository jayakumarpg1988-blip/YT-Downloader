import Foundation
import AVFoundation
import CLame

enum ProcessError: LocalizedError {
    case noTrack(String), exportFailed(String), encodeFailed(String)
    var errorDescription: String? {
        switch self {
        case .noTrack(let s): return "The downloaded file has no \(s) track."
        case .exportFailed(let s): return "Couldn't put the video together: \(s)"
        case .encodeFailed(let s): return "Couldn't convert the audio: \(s)"
        }
    }
}

/// Turns downloaded YouTube streams into the final file, using only Apple's frameworks (plus LAME for MP3).
enum MediaProcessor {

    /// Combines a picture-only MP4 and an M4A into one MP4 without re-encoding.
    static func mux(video: URL, audio: URL, to output: URL) async throws {
        let vAsset = AVURLAsset(url: video)
        let aAsset = AVURLAsset(url: audio)
        guard let vTrack = try await vAsset.loadTracks(withMediaType: .video).first else { throw ProcessError.noTrack("video") }
        guard let aTrack = try await aAsset.loadTracks(withMediaType: .audio).first else { throw ProcessError.noTrack("audio") }
        let vRange = try await vTrack.load(.timeRange)
        let aRange = try await aTrack.load(.timeRange)
        let transform = try await vTrack.load(.preferredTransform)

        let comp = AVMutableComposition()
        guard let cv = comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid),
              let ca = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)
        else { throw ProcessError.exportFailed("no composition track") }
        try cv.insertTimeRange(CMTimeRange(start: vRange.start, duration: vRange.duration), of: vTrack, at: .zero)
        let aDur = CMTimeMinimum(aRange.duration, vRange.duration)
        try ca.insertTimeRange(CMTimeRange(start: aRange.start, duration: aDur), of: aTrack, at: .zero)
        cv.preferredTransform = transform

        try await export(comp, to: output, type: .mp4)
    }

    /// Rewrites a file without re-encoding (turns YouTube's streaming-style M4A/MP4 into a normal file).
    static func remux(_ input: URL, to output: URL, type: AVFileType) async throws {
        try await export(AVURLAsset(url: input), to: output, type: type)
    }

    private static func export(_ asset: AVAsset, to output: URL, type: AVFileType) async throws {
        try? FileManager.default.removeItem(at: output)
        guard let session = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetPassthrough) else {
            throw ProcessError.exportFailed("export not available")
        }
        session.outputURL = output
        session.outputFileType = type
        session.shouldOptimizeForNetworkUse = true
        await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { c.resume() }
        }
        if session.status != .completed {
            throw ProcessError.exportFailed(session.error?.localizedDescription ?? "status \(session.status.rawValue)")
        }
    }

    // MARK: - Audio

    /// Reads the first audio track as interleaved 44.1 kHz stereo PCM and hands each chunk to `body`.
    private static func readPCM(_ input: URL, float: Bool,
                                body: (UnsafeRawBufferPointer, Int) throws -> Void) async throws {
        let asset = AVURLAsset(url: input)
        guard let track = try await asset.loadTracks(withMediaType: .audio).first else { throw ProcessError.noTrack("audio") }
        let reader = try AVAssetReader(asset: asset)
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 2,
            AVLinearPCMBitDepthKey: float ? 32 : 16,
            AVLinearPCMIsFloatKey: float,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ]
        let out = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        out.alwaysCopiesSampleData = false
        reader.add(out)
        guard reader.startReading() else { throw ProcessError.encodeFailed(reader.error?.localizedDescription ?? "can't read") }
        let bytesPerFrame = (float ? 4 : 2) * 2
        while let sample = out.copyNextSampleBuffer() {
            guard let block = CMSampleBufferGetDataBuffer(sample) else { continue }
            let length = CMBlockBufferGetDataLength(block)
            var data = Data(count: length)
            try data.withUnsafeMutableBytes { raw in
                guard let base = raw.baseAddress else { return }
                let status = CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length, destination: base)
                if status != kCMBlockBufferNoErr { throw ProcessError.encodeFailed("read error \(status)") }
            }
            try data.withUnsafeBytes { try body($0, length / bytesPerFrame) }
        }
        if reader.status == .failed { throw ProcessError.encodeFailed(reader.error?.localizedDescription ?? "read failed") }
    }

    /// Encodes the audio to MP3 at a constant bitrate with LAME.
    static func encodeMP3(_ input: URL, to output: URL, kbps: Int, title: String?,
                          progress: ((Double) -> Void)? = nil) async throws {
        guard let lame = lame_init() else { throw ProcessError.encodeFailed("LAME didn't start") }
        defer { lame_close(lame) }
        lame_set_in_samplerate(lame, 44100)
        lame_set_out_samplerate(lame, 44100)
        lame_set_num_channels(lame, 2)
        lame_set_brate(lame, Int32(kbps))
        lame_set_VBR(lame, vbr_off)
        lame_set_quality(lame, 2)
        if let title {
            id3tag_init(lame)
            id3tag_v2_only(lame)
            _ = title.withCString { id3tag_set_title(lame, $0) }
        }
        guard lame_init_params(lame) >= 0 else { throw ProcessError.encodeFailed("bad MP3 settings") }

        try? FileManager.default.removeItem(at: output)
        FileManager.default.createFile(atPath: output.path, contents: nil)
        let handle = try FileHandle(forWritingTo: output)
        defer { try? handle.close() }

        let duration = (try? await AVURLAsset(url: input).load(.duration).seconds) ?? 0
        var framesDone = 0
        var mp3 = [UInt8](repeating: 0, count: 1 << 20)
        try await readPCM(input, float: true) { raw, frames in
            guard frames > 0 else { return }
            let needed = frames * 5 / 4 + 7200
            if mp3.count < needed { mp3 = [UInt8](repeating: 0, count: needed) }
            let samples = raw.bindMemory(to: Float.self)
            let n = mp3.withUnsafeMutableBufferPointer { buf in
                lame_encode_buffer_interleaved_ieee_float(lame, samples.baseAddress, Int32(frames),
                                                         buf.baseAddress, Int32(buf.count))
            }
            if n < 0 { throw ProcessError.encodeFailed("MP3 encoder error \(n)") }
            if n > 0 { handle.write(Data(mp3[0..<Int(n)])) }
            framesDone += frames
            if duration > 0 { progress?(min(1, Double(framesDone) / 44100 / duration)) }
        }
        let n = mp3.withUnsafeMutableBufferPointer { lame_encode_flush(lame, $0.baseAddress, Int32($0.count)) }
        if n > 0 { handle.write(Data(mp3[0..<Int(n)])) }
    }

    /// Re-encodes the audio to AAC (M4A) at the given bitrate.
    static func encodeAAC(_ input: URL, to output: URL, kbps: Int) async throws {
        let asset = AVURLAsset(url: input)
        guard let track = try await asset.loadTracks(withMediaType: .audio).first else { throw ProcessError.noTrack("audio") }
        let reader = try AVAssetReader(asset: asset)
        let readerOut = AVAssetReaderTrackOutput(track: track, outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 2,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ])
        reader.add(readerOut)

        try? FileManager.default.removeItem(at: output)
        let writer = try AVAssetWriter(outputURL: output, fileType: .m4a)
        var layout = AudioChannelLayout()
        layout.mChannelLayoutTag = kAudioChannelLayoutTag_Stereo
        let writerIn = AVAssetWriterInput(mediaType: .audio, outputSettings: [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 2,
            AVEncoderBitRateKey: kbps * 1000,
            AVChannelLayoutKey: Data(bytes: &layout, count: MemoryLayout<AudioChannelLayout>.size),
        ])
        writerIn.expectsMediaDataInRealTime = false
        writer.add(writerIn)

        guard reader.startReading() else { throw ProcessError.encodeFailed(reader.error?.localizedDescription ?? "can't read") }
        guard writer.startWriting() else { throw ProcessError.encodeFailed(writer.error?.localizedDescription ?? "can't write") }
        writer.startSession(atSourceTime: .zero)

        let queue = DispatchQueue(label: "aac.encode")
        await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in
            writerIn.requestMediaDataWhenReady(on: queue) {
                while writerIn.isReadyForMoreMediaData {
                    if let buf = readerOut.copyNextSampleBuffer() {
                        if !writerIn.append(buf) { reader.cancelReading(); writerIn.markAsFinished(); c.resume(); return }
                    } else {
                        writerIn.markAsFinished()
                        c.resume()
                        return
                    }
                }
            }
        }
        await writer.finishWriting()
        if writer.status != .completed {
            throw ProcessError.encodeFailed(writer.error?.localizedDescription ?? "status \(writer.status.rawValue)")
        }
        if reader.status == .failed {
            throw ProcessError.encodeFailed(reader.error?.localizedDescription ?? "read failed")
        }
    }
}
