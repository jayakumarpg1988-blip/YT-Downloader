import Foundation
import VideoToolbox

@MainActor
final class AppModel: ObservableObject {
    @Published var link = ""
    /// 4K is pre-selected each time the app opens, like on Android.
    @Published var quality: Quality = .p2160
    @Published private(set) var details: VideoDetails?
    @Published private(set) var lookingUp = false
    @Published var lookupError: String?

    private var lookupTask: Task<Void, Never>?

    /// iPhone 15 Pro and newer decode AV1, which YouTube uses for 2K, 4K and 8K in MP4.
    let supportsAV1: Bool = VTIsHardwareDecodeSupported(kCMVideoCodecType_AV1)

    func setLink(_ text: String) {
        link = VideoLookup.extractLink(from: text) ?? text.trimmingCharacters(in: .whitespacesAndNewlines)
        lookup()
    }

    func lookup() {
        let current = link
        guard !current.isEmpty else { return }
        lookupTask?.cancel()
        details = nil
        lookupError = nil
        lookingUp = true
        lookupTask = Task {
            do {
                let found = try await VideoLookup.lookup(current)
                guard !Task.isCancelled else { return }
                details = found
                if !quality.audioOnly && !found.videoQualities.contains(quality) {
                    quality = .best
                }
            } catch {
                guard !Task.isCancelled else { return }
                lookupError = error.localizedDescription
            }
            lookingUp = false
        }
    }

    /// Handles ytdl://open?url=<link>, sent by the Share button extension.
    func handleOpen(_ url: URL) {
        guard url.scheme == "ytdl" else { return }
        let target = URLComponents(url: url, resolvingAgainstBaseURL: false)?
            .queryItems?.first(where: { $0.name == "url" })?.value
        if let target, !target.isEmpty { setLink(target) }
    }

    func download() {
        guard let details else { return }
        let q = quality
        Task { await DownloadManager.shared.start(details: details, quality: q) }
    }
}
