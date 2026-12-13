import Foundation
import YouTubeKit

/// One downloadable/playable stream, reduced to what the app needs (and can save to disk).
struct StreamRef: Codable, Hashable {
    let url: URL
    let height: Int?
    let codec: String
    let hasAudio: Bool

    /// Byte size from the `clen` parameter YouTube puts in its stream links, when present.
    var knownSize: Int64? {
        URLComponents(url: url, resolvingAgainstBaseURL: false)?
            .queryItems?.first(where: { $0.name == "clen" })?.value.flatMap { Int64($0) }
    }
}

struct VideoDetails {
    let videoID: String
    let title: String
    let thumbnail: URL?
    /// Picture-only streams this iPhone can play, one per height, highest first.
    let videoStreams: [StreamRef]
    /// Best AAC (M4A) audio stream.
    let audio: StreamRef?
    /// Streams that already have picture and sound together (usually 360p), highest first.
    let progressive: [StreamRef]
    /// YouTube can refuse a stream for a few seconds after lookup (pre-roll ads).
    let availableAt: Date

    var heights: [Int] {
        Array(Set(videoStreams.compactMap(\.height) + progressive.compactMap(\.height))).sorted(by: >)
    }

    /// Video qualities to offer: Top quality plus each tier this video has in a format the phone can play.
    var videoQualities: [Quality] {
        let hs = Set(heights)
        return Quality.video.filter { q in
            guard let h = q.maxHeight else { return !hs.isEmpty }
            return hs.contains(h)
        }
    }

    /// The streams to fetch for a choice: picture (or audio) first, then the separate audio track if needed.
    func streams(for q: Quality) -> [StreamRef]? {
        if q.audioOnly {
            if let a = audio { return [a] }
            if let p = progressive.first { return [p] }
            return nil
        }
        let limit = q.maxHeight ?? Int.max
        if let v = videoStreams.first(where: { ($0.height ?? 0) <= limit }), let a = audio {
            return [v, a]
        }
        if let p = progressive.first(where: { ($0.height ?? 0) <= limit }) ?? progressive.last {
            return [p]
        }
        return nil
    }

    /// Playable preview options (label, streams), highest first.
    var previewOptions: [(label: String, height: Int, streams: [StreamRef])] {
        var out: [(String, Int, [StreamRef])] = []
        if let a = audio {
            for v in videoStreams { if let h = v.height { out.append((Quality.label(forHeight: h), h, [v, a])) } }
        }
        for p in progressive {
            if let h = p.height, !out.contains(where: { $0.1 == h }) { out.append((Quality.label(forHeight: h), h, [p])) }
        }
        return out.sorted { $0.1 > $1.1 }.map { (label: $0.0, height: $0.1, streams: $0.2) }
    }
}

enum LookupError: LocalizedError {
    case badLink, noStreams
    var errorDescription: String? {
        switch self {
        case .badLink: return "That doesn't look like a YouTube video link."
        case .noStreams: return "YouTube didn't offer a version of this video that this iPhone can play."
        }
    }
}

enum VideoLookup {

    /// Finds a YouTube link inside shared or pasted text.
    static func extractLink(from text: String) -> String? {
        let pattern = #"https?://(www\.|m\.|music\.)?(youtube\.com|youtu\.be)/[^\s]+"#
        guard let r = text.range(of: pattern, options: .regularExpression) else { return nil }
        return String(text[r])
    }

    static func lookup(_ link: String) async throws -> VideoDetails {
        let trimmed = link.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: extractLink(from: trimmed) ?? trimmed) else { throw LookupError.badLink }
        // Local extraction first; if YouTube changed something, fall back to YouTubeKit's remote helper.
        let yt = YouTube(url: url, methods: [.local, .remote])
        guard !yt.videoID.isEmpty else { throw LookupError.badLink }

        let all: [YouTubeKit.Stream] = try await yt.streams
        let meta = try? await yt.metadata

        func ref(_ s: YouTubeKit.Stream) -> StreamRef {
            StreamRef(url: s.url, height: s.videoResolution, codec: codecName(s), hasAudio: s.includesAudioTrack)
        }

        // Picture-only MP4 streams the phone can decode (H.264 everywhere, AV1 on iPhone 15 Pro and newer).
        let videoOnly = all.filter {
            $0.includesVideoTrack && !$0.includesAudioTrack && $0.fileExtension == .mp4
                && $0.isNativelyPlayable && ($0.videoResolution ?? 0) > 0
        }
        var perHeight: [Int: YouTubeKit.Stream] = [:]
        for s in videoOnly {
            let h = s.videoResolution!
            if let cur = perHeight[h] {
                if (rank(s), s.bitrate ?? 0) > (rank(cur), cur.bitrate ?? 0) { perHeight[h] = s }
            } else {
                perHeight[h] = s
            }
        }
        let videoStreams = perHeight.keys.sorted(by: >).map { ref(perHeight[$0]!) }

        let audio = all
            .filter { $0.includesAudioTrack && !$0.includesVideoTrack && $0.fileExtension == .m4a }
            .max { ($0.bitrate ?? 0) < ($1.bitrate ?? 0) }
            .map(ref)

        let progressive = all
            .filter { $0.includesVideoAndAudioTrack && $0.fileExtension == .mp4 && $0.isNativelyPlayable }
            .sorted { ($0.videoResolution ?? 0) > ($1.videoResolution ?? 0) }
            .map(ref)

        if videoStreams.isEmpty && progressive.isEmpty && audio == nil { throw LookupError.noStreams }

        let availableAt = all.map(\.availableAt).max() ?? Date()
        let title = (meta?.title).flatMap { $0.isEmpty ? nil : $0 } ?? "YouTube video \(yt.videoID)"
        let thumb = meta?.thumbnail?.url ?? URL(string: "https://i.ytimg.com/vi/\(yt.videoID)/hqdefault.jpg")
        return VideoDetails(videoID: yt.videoID, title: title, thumbnail: thumb, videoStreams: videoStreams,
                            audio: audio, progressive: progressive, availableAt: availableAt)
    }

    /// H.264 is preferred at equal height because it plays everywhere (PCs, older phones, editors).
    private static func rank(_ s: YouTubeKit.Stream) -> Int {
        switch s.videoCodec {
        case .avc1: return 3
        case .av1: return 2
        default: return 1
        }
    }

    private static func codecName(_ s: YouTubeKit.Stream) -> String {
        switch s.videoCodec {
        case .avc1: return "h264"
        case .av1: return "av1"
        case .vp9: return "vp9"
        case .mp4v: return "mp4v"
        default: return s.includesAudioTrack ? "aac" : "unknown"
        }
    }
}
