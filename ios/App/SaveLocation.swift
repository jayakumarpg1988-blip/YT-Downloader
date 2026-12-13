import Foundation
import Photos

struct SavedFile: Codable, Equatable {
    let name: String
    /// A copy the app can play or share right away.
    let localURL: URL
    let location: String
    let isVideo: Bool
}

/// Where finished downloads go: the app's own folder in the Files app (default), or a folder the user picked.
final class SaveSettings: ObservableObject {
    static let shared = SaveSettings()

    private let defaults = UserDefaults.standard
    @Published private(set) var folderName: String?
    @Published var alsoSaveToPhotos: Bool {
        didSet { defaults.set(alsoSaveToPhotos, forKey: "alsoPhotos") }
    }

    static let defaultLabel = "Files › On My iPhone › YT Downloader"

    private init() {
        folderName = defaults.string(forKey: "folderName")
        alsoSaveToPhotos = defaults.bool(forKey: "alsoPhotos")
    }

    var label: String { folderName.map { "Files › \($0)" } ?? Self.defaultLabel }

    func setFolder(_ url: URL) throws {
        let ok = url.startAccessingSecurityScopedResource()
        defer { if ok { url.stopAccessingSecurityScopedResource() } }
        let data = try url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil)
        defaults.set(data, forKey: "folderBookmark")
        defaults.set(url.lastPathComponent, forKey: "folderName")
        folderName = url.lastPathComponent
    }

    func useDefaultFolder() {
        defaults.removeObject(forKey: "folderBookmark")
        defaults.removeObject(forKey: "folderName")
        folderName = nil
    }

    func customFolder() -> URL? {
        guard let data = defaults.data(forKey: "folderBookmark") else { return nil }
        var stale = false
        guard let url = try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) else {
            return nil
        }
        if stale, let fresh = try? url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            defaults.set(fresh, forKey: "folderBookmark")
        }
        return url
    }

    static var appFolder: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    /// Keeps the last finished file for in-app playback when it was saved outside the app.
    static var lastFileFolder: URL {
        let u = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("last", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }

    /// Moves a finished file to its destination and returns where it went.
    func save(_ file: URL, isVideo: Bool) async throws -> SavedFile {
        let fm = FileManager.default
        let name = file.lastPathComponent
        var places: [String] = []
        var localURL: URL

        if let folder = customFolder() {
            let ok = folder.startAccessingSecurityScopedResource()
            defer { if ok { folder.stopAccessingSecurityScopedResource() } }
            let dest = Self.uniqueURL(in: folder, name: name)
            var coordError: NSError?
            var copyError: Error?
            NSFileCoordinator().coordinate(writingItemAt: dest, options: .forReplacing, error: &coordError) { url in
                do { try fm.copyItem(at: file, to: url) } catch { copyError = error }
            }
            if let e = copyError ?? coordError { throw e }
            places.append("Files › \(folder.lastPathComponent)")
            // Keep one copy inside the app so "Play" and "Share" work.
            for old in (try? fm.contentsOfDirectory(at: Self.lastFileFolder, includingPropertiesForKeys: nil)) ?? [] {
                try? fm.removeItem(at: old)
            }
            localURL = Self.lastFileFolder.appendingPathComponent(dest.lastPathComponent)
            try? fm.removeItem(at: localURL)
            try fm.moveItem(at: file, to: localURL)
        } else {
            let dest = Self.uniqueURL(in: Self.appFolder, name: name)
            try fm.moveItem(at: file, to: dest)
            localURL = dest
            places.append(Self.defaultLabel)
        }

        if isVideo && alsoSaveToPhotos {
            do {
                try await Self.addToPhotos(localURL)
                places.append("Photos")
            } catch {
                places.append("not Photos (\(error.localizedDescription))")
            }
        }
        return SavedFile(name: localURL.lastPathComponent, localURL: localURL,
                         location: places.joined(separator: " and "), isVideo: isVideo)
    }

    static func addToPhotos(_ url: URL) async throws {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            throw NSError(domain: "YTDownloader", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "Photos access is off. Turn it on in Settings › YT Downloader"])
        }
        try await PHPhotoLibrary.shared().performChanges {
            _ = PHAssetCreationRequest.creationRequestForAssetFromVideo(atFileURL: url)
        }
    }

    static func uniqueURL(in folder: URL, name: String) -> URL {
        let fm = FileManager.default
        var candidate = folder.appendingPathComponent(name)
        let base = (name as NSString).deletingPathExtension
        let ext = (name as NSString).pathExtension
        var i = 2
        while fm.fileExists(atPath: candidate.path) {
            candidate = folder.appendingPathComponent("\(base) (\(i)).\(ext)")
            i += 1
        }
        return candidate
    }

    /// File-system-safe version of a video title.
    static func safeName(_ title: String) -> String {
        let bad = CharacterSet(charactersIn: "/\\?%*|\"<>:\n\r\t")
        let cleaned = title.components(separatedBy: bad).joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let short = String(cleaned.prefix(150))
        return short.isEmpty ? "video" : short
    }
}
