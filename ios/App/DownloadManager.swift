import Foundation
import UIKit
import UserNotifications

/// Runs downloads in an iOS background URL session, so they keep going when the app is closed.
/// Each stream is fetched in 10 MB pieces (YouTube slows down single long requests), then the
/// pieces are joined, the picture and sound are combined, and the file is saved.
final class DownloadManager: NSObject, ObservableObject {
    static let shared = DownloadManager()
    static let sessionID = "com.jp.ytdownloader.background"
    private static let chunkSize: Int64 = 10 * 1024 * 1024

    enum Status: Equatable {
        case starting
        case downloading(fraction: Double, etaSec: Int?)
        case saving(String)
        case done(SavedFile)
        case failed(String)
    }

    struct Part: Codable {
        var url: URL
        var size: Int64?
        var chunks: Int
        var done: Set<Int> = []
        var isAudio: Bool
    }

    struct Job: Codable {
        let id: UUID
        let title: String
        let quality: Quality
        var parts: [Part]
    }

    @Published private(set) var job: Job?
    @Published private(set) var status: Status?

    var active: Bool {
        switch status {
        case .starting, .downloading, .saving: return true
        default: return false
        }
    }

    /// Set by the app delegate when iOS wakes the app for finished background transfers.
    var backgroundCompletionHandler: (() -> Void)?

    private var session: URLSession!
    private var bytes: [String: Int64] = [:]
    private var retries: [String: Int] = [:]
    private var lastUpdate = Date.distantPast
    private var speedSamples: [(Date, Int64)] = []
    private var finishing = false

    private override init() {
        super.init()
        let config = URLSessionConfiguration.background(withIdentifier: Self.sessionID)
        config.isDiscretionary = false
        config.sessionSendsLaunchEvents = true
        config.httpMaximumConnectionsPerHost = 4
        config.timeoutIntervalForResource = 60 * 60 * 24
        session = URLSession(configuration: config, delegate: self, delegateQueue: .main)
        restore()
    }

    // MARK: - Files

    private static var root: URL {
        let u = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("downloads", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }
    private static var stateFile: URL { root.appendingPathComponent("job.json") }
    private func dir(_ job: Job) -> URL {
        let u = Self.root.appendingPathComponent(job.id.uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }
    private func chunkFile(_ job: Job, _ p: Int, _ c: Int) -> URL { dir(job).appendingPathComponent("p\(p)_c\(c)") }

    private func persist() {
        if let job, let data = try? JSONEncoder().encode(job) {
            try? data.write(to: Self.stateFile, options: .atomic)
        } else {
            try? FileManager.default.removeItem(at: Self.stateFile)
        }
    }

    /// Picks up a download that was running when the app was closed or killed.
    private func restore() {
        guard let data = try? Data(contentsOf: Self.stateFile),
              let saved = try? JSONDecoder().decode(Job.self, from: data) else { return }
        job = saved
        status = .downloading(fraction: 0, etaSec: nil)
        for (p, part) in saved.parts.enumerated() {
            for c in part.done {
                bytes["\(p)|\(c)"] = (try? FileManager.default.attributesOfItem(atPath: chunkFile(saved, p, c).path)[.size] as? Int64) ?? 0
            }
        }
        session.getAllTasks { tasks in
            DispatchQueue.main.async {
                guard let job = self.job else { return }
                let running = Set(tasks.compactMap { $0.taskDescription })
                for (p, part) in job.parts.enumerated() {
                    for c in 0..<part.chunks where !part.done.contains(c) && !running.contains(self.key(job, p, c)) {
                        self.schedule(job, p, c)
                    }
                }
                self.checkFinished()
            }
        }
    }

    // MARK: - Start / cancel

    @MainActor
    func start(details: VideoDetails, quality: Quality) async {
        guard !active else { return }
        guard let streams = details.streams(for: quality) else {
            status = .failed("This quality isn't available for this video.")
            return
        }
        status = .starting
        requestNotificationPermission()
        let delay = details.availableAt.timeIntervalSinceNow
        if delay > 0 { try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000)) }

        var parts: [Part] = []
        for s in streams {
            var size = s.knownSize
            if size == nil { size = await Self.headSize(s.url) }
            let chunks = size.map { max(1, Int(($0 + Self.chunkSize - 1) / Self.chunkSize)) } ?? 1
            parts.append(Part(url: s.url, size: size, chunks: chunks, isAudio: s.height == nil))
        }
        let job = Job(id: UUID(), title: details.title, quality: quality, parts: parts)
        self.job = job
        bytes = [:]
        retries = [:]
        speedSamples = []
        finishing = false
        persist()
        status = .downloading(fraction: 0, etaSec: nil)
        for (p, part) in parts.enumerated() {
            for c in 0..<part.chunks { schedule(job, p, c) }
        }
    }

    func cancel() {
        let current = job
        session.getAllTasks { tasks in tasks.forEach { $0.cancel() } }
        job = nil
        status = nil
        persist()
        if let current { try? FileManager.default.removeItem(at: dir(current)) }
    }

    /// Hides a finished result once the user has seen it.
    func clear() {
        if !active { status = nil }
    }

    private func key(_ job: Job, _ p: Int, _ c: Int) -> String { "\(job.id.uuidString)|\(p)|\(c)" }

    private func schedule(_ job: Job, _ p: Int, _ c: Int) {
        let part = job.parts[p]
        var url = part.url
        if let size = part.size, part.chunks > 1 || size > 0 {
            let start = Int64(c) * Self.chunkSize
            let end = min(size, start + Self.chunkSize) - 1
            var comps = URLComponents(url: url, resolvingAgainstBaseURL: false)!
            var items = comps.queryItems ?? []
            items.removeAll { $0.name == "range" }
            items.append(URLQueryItem(name: "range", value: "\(start)-\(end)"))
            comps.queryItems = items
            url = comps.url ?? url
        }
        var request = URLRequest(url: url)
        request.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
                         forHTTPHeaderField: "User-Agent")
        let task = session.downloadTask(with: request)
        task.taskDescription = key(job, p, c)
        if let size = part.size {
            task.countOfBytesClientExpectsToReceive = min(Self.chunkSize, size)
        }
        task.resume()
    }

    private static func headSize(_ url: URL) async -> Int64? {
        var req = URLRequest(url: url)
        req.httpMethod = "HEAD"
        guard let (_, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, http.expectedContentLength > 0 else { return nil }
        return http.expectedContentLength
    }

    private func parse(_ task: URLSessionTask) -> (Int, Int)? {
        guard let job, let d = task.taskDescription else { return nil }
        let bits = d.split(separator: "|")
        guard bits.count == 3, bits[0] == job.id.uuidString, let p = Int(bits[1]), let c = Int(bits[2]) else { return nil }
        return (p, c)
    }

    // MARK: - Progress

    private func updateProgress(force: Bool = false) {
        guard let job, !finishing else { return }
        let now = Date()
        if !force && now.timeIntervalSince(lastUpdate) < 0.25 { return }
        lastUpdate = now
        let total = job.parts.reduce(Int64(0)) { $0 + ($1.size ?? 0) }
        let got = bytes.values.reduce(0, +)
        speedSamples.append((now, got))
        speedSamples.removeAll { now.timeIntervalSince($0.0) > 8 }
        var eta: Int?
        if total > 0, let first = speedSamples.first, now.timeIntervalSince(first.0) > 1.5 {
            let rate = Double(got - first.1) / now.timeIntervalSince(first.0)
            if rate > 0 { eta = Int(Double(total - got) / rate) }
        }
        let fraction = total > 0 ? min(1, Double(got) / Double(total)) : 0
        status = .downloading(fraction: fraction, etaSec: eta)
    }

    private func fail(_ message: String) {
        let current = job
        session.getAllTasks { tasks in tasks.forEach { $0.cancel() } }
        job = nil
        persist()
        if let current { try? FileManager.default.removeItem(at: dir(current)) }
        status = .failed(message)
        notify(title: "Download failed", body: message)
    }

    // MARK: - Finish

    private func checkFinished() {
        guard let job, !finishing else { return }
        guard job.parts.allSatisfy({ $0.done.count == $0.chunks }) else { return }
        finishing = true
        // Ask iOS for extra time, in case the app is in the background when the last piece arrives.
        let bg = BackgroundTime()
        Task { @MainActor in
            defer { bg.end() }
            do {
                let saved = try await self.assemble(job)
                self.job = nil
                self.persist()
                try? FileManager.default.removeItem(at: self.dir(job))
                self.finishing = false
                self.status = .done(saved)
                self.notify(title: "Download finished", body: "\(job.title) is saved to \(saved.location).")
            } catch {
                self.finishing = false
                self.fail(error.localizedDescription)
            }
        }
    }

    @MainActor
    private func assemble(_ job: Job) async throws -> SavedFile {
        status = .saving("Joining the pieces…")
        let fm = FileManager.default
        let folder = dir(job)
        var partFiles: [URL] = []
        for (p, part) in job.parts.enumerated() {
            let out = folder.appendingPathComponent("part\(p).\(part.isAudio ? "m4a" : "mp4")")
            try? fm.removeItem(at: out)
            fm.createFile(atPath: out.path, contents: nil)
            let handle = try FileHandle(forWritingTo: out)
            for c in 0..<part.chunks {
                let chunk = chunkFile(job, p, c)
                let reader = try FileHandle(forReadingFrom: chunk)
                while let data = try reader.read(upToCount: 4 << 20), !data.isEmpty {
                    try handle.write(contentsOf: data)
                }
                try reader.close()
                try? fm.removeItem(at: chunk)
            }
            try handle.close()
            partFiles.append(out)
        }

        let q = job.quality
        let outDir = folder.appendingPathComponent("out", isDirectory: true)
        try? fm.createDirectory(at: outDir, withIntermediateDirectories: true)
        let output = outDir.appendingPathComponent("\(SaveSettings.safeName(job.title)).\(q.fileExtension)")

        if q.audioOnly {
            let source = partFiles[0]
            if q.isMP3 {
                status = .saving("Making the MP3…")
                try await MediaProcessor.encodeMP3(source, to: output, kbps: q.audioKbps ?? 320, title: job.title) { f in
                    DispatchQueue.main.async { self.status = .saving("Making the MP3… \(Int(f * 100))%") }
                }
            } else if let kbps = q.audioKbps {
                status = .saving("Converting the audio…")
                try await MediaProcessor.encodeAAC(source, to: output, kbps: kbps)
            } else {
                status = .saving("Saving the audio…")
                try await MediaProcessor.remux(source, to: output, type: .m4a)
            }
        } else {
            status = .saving("Combining picture and sound…")
            if partFiles.count == 2 {
                try await MediaProcessor.mux(video: partFiles[0], audio: partFiles[1], to: output)
            } else {
                try await MediaProcessor.remux(partFiles[0], to: output, type: .mp4)
            }
        }
        status = .saving("Saving the file…")
        return try await SaveSettings.shared.save(output, isVideo: !q.audioOnly)
    }

    // MARK: - Notifications

    private func requestNotificationPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    private func notify(title: String, body: String) {
        guard UIApplication.shared.applicationState != .active else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }
}

extension DownloadManager: URLSessionDownloadDelegate {

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard case let (p, c)? = parse(downloadTask) else { return }
        bytes["\(p)|\(c)"] = totalBytesWritten
        updateProgress()
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard var job, case let (p, c)? = parse(downloadTask) else { return }
        let code = (downloadTask.response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            // Handled in didCompleteWithError as a retry.
            retries["\(p)|\(c)|code"] = code
            return
        }
        let dest = chunkFile(job, p, c)
        try? FileManager.default.removeItem(at: dest)
        do {
            try FileManager.default.moveItem(at: location, to: dest)
        } catch {
            retries["\(p)|\(c)|code"] = -1
            return
        }
        let size = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? Int64) ?? 0
        bytes["\(p)|\(c)"] = size
        job.parts[p].done.insert(c)
        self.job = job
        persist()
        updateProgress(force: true)
        checkFinished()
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let job, case let (p, c)? = parse(task) else { return }
        if job.parts[p].done.contains(c) { return }
        if let e = error as? URLError, e.code == .cancelled { return }
        let code = retries.removeValue(forKey: "\(p)|\(c)|code")
        let k = "\(p)|\(c)"
        let attempts = (retries[k] ?? 0) + 1
        retries[k] = attempts
        bytes[k] = 0
        if attempts <= 3 {
            schedule(job, p, c)
        } else if code == 403 {
            fail("YouTube refused the download (it may have expired). Look up the video again and retry.")
        } else {
            fail(error?.localizedDescription ?? "The download stopped (HTTP \(code ?? 0)).")
        }
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        DispatchQueue.main.async {
            self.backgroundCompletionHandler?()
            self.backgroundCompletionHandler = nil
        }
    }
}

/// Wraps UIApplication's background-task assertion so it can be ended from any closure.
final class BackgroundTime {
    private var id: UIBackgroundTaskIdentifier = .invalid
    init() {
        id = UIApplication.shared.beginBackgroundTask(withName: "finish-download") { [weak self] in self?.end() }
    }
    func end() {
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}
