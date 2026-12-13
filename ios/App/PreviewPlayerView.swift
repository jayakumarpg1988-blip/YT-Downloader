import SwiftUI
import AVKit

/// Streams the video inside the app at a chosen quality, before downloading.
struct PreviewPlayerView: View {
    let details: VideoDetails
    @Environment(\.dismiss) private var dismiss
    @State private var player = AVPlayer()
    @State private var height: Int
    @State private var loading = true
    @State private var error: String?

    init(details: VideoDetails, preferredHeight: Int?) {
        self.details = details
        let options = details.previewOptions
        let start = options.first(where: { $0.height <= (preferredHeight ?? Int.max) })?.height ?? options.first?.height ?? 0
        _height = State(initialValue: start)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                ZStack {
                    VideoPlayer(player: player)
                    if loading { ProgressView().tint(.white) }
                }
                .aspectRatio(16 / 9, contentMode: .fit)
                .background(Color.black)

                if let error {
                    Text(error).foregroundStyle(.red).font(.footnote).padding(.horizontal)
                }

                Picker("Quality", selection: $height) {
                    ForEach(details.previewOptions, id: \.height) { Text($0.label).tag($0.height) }
                }
                .pickerStyle(.menu)

                Text(details.title).font(.headline).multilineTextAlignment(.center).padding(.horizontal)
                Spacer()
            }
            .navigationTitle("Preview")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { player.pause(); dismiss() } }
            }
        }
        .task(id: height) { await load() }
        .onDisappear { player.pause() }
    }

    private func load() async {
        guard let option = details.previewOptions.first(where: { $0.height == height }) else { return }
        let resumeAt = player.currentTime()
        loading = true
        error = nil
        do {
            let item = try await Self.makeItem(option.streams)
            player.replaceCurrentItem(with: item)
            if resumeAt.seconds > 0 { await player.seek(to: resumeAt) }
            player.play()
        } catch {
            self.error = "Couldn't play this quality: \(error.localizedDescription)"
        }
        loading = false
    }

    /// Joins the separate picture and sound streams so AVPlayer can play them together.
    static func makeItem(_ streams: [StreamRef]) async throws -> AVPlayerItem {
        guard let first = streams.first else { throw LookupError.noStreams }
        if streams.count == 1 { return AVPlayerItem(url: first.url) }
        let vAsset = AVURLAsset(url: first.url)
        let aAsset = AVURLAsset(url: streams[1].url)
        guard let vTrack = try await vAsset.loadTracks(withMediaType: .video).first,
              let aTrack = try await aAsset.loadTracks(withMediaType: .audio).first else { throw LookupError.noStreams }
        let vRange = try await vTrack.load(.timeRange)
        let aRange = try await aTrack.load(.timeRange)
        let comp = AVMutableComposition()
        let cv = comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid)
        let ca = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)
        try cv?.insertTimeRange(vRange, of: vTrack, at: .zero)
        try ca?.insertTimeRange(CMTimeRange(start: aRange.start, duration: CMTimeMinimum(aRange.duration, vRange.duration)),
                                of: aTrack, at: .zero)
        return AVPlayerItem(asset: comp)
    }
}

/// Plays a downloaded file.
struct FilePlayerView: View {
    let file: SavedFile
    @Environment(\.dismiss) private var dismiss
    @State private var player: AVPlayer?

    var body: some View {
        NavigationStack {
            VideoPlayer(player: player)
                .ignoresSafeArea(edges: .bottom)
                .navigationTitle(file.name)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) { Button("Done") { player?.pause(); dismiss() } }
                }
        }
        .onAppear {
            let p = AVPlayer(url: file.localURL)
            player = p
            p.play()
        }
        .onDisappear { player?.pause() }
    }
}
