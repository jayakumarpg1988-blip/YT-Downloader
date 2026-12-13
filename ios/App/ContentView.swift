import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var downloads: DownloadManager
    @EnvironmentObject private var saveSettings: SaveSettings

    @State private var audioTab = false
    @State private var showPreview = false
    @State private var playFile: SavedFile?
    @State private var pickFolder = false
    @State private var folderError: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    linkSection
                    if model.lookingUp {
                        HStack(spacing: 10) { ProgressView(); Text("Looking up the video…") }
                    }
                    if let err = model.lookupError {
                        errorBox(err)
                    }
                    if let d = model.details {
                        videoCard(d)
                        qualitySection(d)
                        saveSection
                        statusSection
                        downloadButton
                    } else {
                        statusSection
                    }
                    Text("Only download videos you own or have permission to save.")
                        .font(.caption2).foregroundStyle(.secondary)
                }
                .padding()
            }
            .navigationTitle("▶ YT Downloader")
            .scrollDismissesKeyboard(.interactively)
        }
        .sheet(isPresented: $showPreview) {
            if let d = model.details {
                PreviewPlayerView(details: d, preferredHeight: model.quality.maxHeight)
            }
        }
        .sheet(item: $playFile) { FilePlayerView(file: $0) }
        .fileImporter(isPresented: $pickFolder, allowedContentTypes: [.folder]) { result in
            switch result {
            case .success(let url):
                do { try saveSettings.setFolder(url) } catch { folderError = error.localizedDescription }
            case .failure(let error):
                folderError = error.localizedDescription
            }
        }
        .onChange(of: model.quality) { q in audioTab = q.audioOnly }
    }

    // MARK: - Link

    private var linkSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            TextField("https://youtu.be/…", text: $model.link)
                .textFieldStyle(.roundedBorder)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit { model.lookup() }
            HStack {
                PasteButton(payloadType: String.self) { strings in
                    if let s = strings.first { Task { @MainActor in model.setLink(s) } }
                }
                .buttonBorderShape(.capsule)
                .labelStyle(.titleAndIcon)
                Spacer()
                Button("Look up") { model.lookup() }
                    .buttonStyle(.bordered)
                    .disabled(model.link.isEmpty || model.lookingUp)
            }
            Text("Tip: in the YouTube app tap Share › More › YT Downloader, or copy the link and tap Paste.")
                .font(.caption).foregroundStyle(.secondary)
        }
    }

    // MARK: - Video

    private func videoCard(_ d: VideoDetails) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack {
                AsyncImage(url: d.thumbnail) { img in
                    img.resizable().aspectRatio(16 / 9, contentMode: .fill)
                } placeholder: {
                    Rectangle().fill(Color.gray.opacity(0.2)).aspectRatio(16 / 9, contentMode: .fit)
                }
                .clipped()
                Button { showPreview = true } label: {
                    Image(systemName: "play.circle.fill")
                        .font(.system(size: 56))
                        .foregroundStyle(.white, .black.opacity(0.5))
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            Text(d.title).font(.headline)
            Button { showPreview = true } label: { Label("Preview", systemImage: "play.rectangle") }
                .buttonStyle(.bordered)
        }
    }

    // MARK: - Quality

    private func qualitySection(_ d: VideoDetails) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Picker("Type", selection: $audioTab) {
                Text("🎬  Video").tag(false)
                Text("🎵  Audio").tag(true)
            }
            .pickerStyle(.segmented)
            .onChange(of: audioTab) { audio in
                if audio && !model.quality.audioOnly { model.quality = .mp3_320 }
                if !audio && model.quality.audioOnly {
                    model.quality = d.videoQualities.contains(.p2160) ? .p2160 : .best
                }
            }

            let choices = audioTab ? Quality.audio : d.videoQualities
            ForEach(choices) { q in
                Button { model.quality = q } label: {
                    HStack(spacing: 12) {
                        Image(systemName: model.quality == q ? "largecircle.fill.circle" : "circle")
                            .foregroundStyle(model.quality == q ? Color.accentColor : .secondary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(q.label).foregroundStyle(.primary)
                            Text(hint(q, d)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            if !audioTab && !model.supportsAV1 {
                Text("2K, 4K and 8K need an iPhone 15 Pro or newer, because YouTube sends them in a format (AV1) older iPhones can't play. This iPhone goes up to 1080p.")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    private func hint(_ q: Quality, _ d: VideoDetails) -> String {
        if q == .best, let h = d.heights.first { return "Best for this iPhone: \(Quality.label(forHeight: h))" }
        return q.hint
    }

    // MARK: - Save location

    private var saveSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Save to").font(.subheadline.bold())
            HStack {
                Text("📁 \(saveSettings.label)").font(.callout).lineLimit(2)
                Spacer()
                Button("Change") { pickFolder = true }.buttonStyle(.bordered)
            }
            if saveSettings.folderName != nil {
                Button("Use default (\(SaveSettings.defaultLabel))") { saveSettings.useDefaultFolder() }
                    .font(.caption)
            }
            Toggle("Also save videos to Photos", isOn: $saveSettings.alsoSaveToPhotos)
                .font(.callout)
            if let folderError { Text(folderError).font(.caption).foregroundStyle(.red) }
        }
    }

    // MARK: - Download / status

    private var downloadButton: some View {
        Button {
            model.download()
        } label: {
            Text("Download \(model.quality.label)").frame(maxWidth: .infinity).padding(.vertical, 6)
        }
        .buttonStyle(.borderedProminent)
        .disabled(downloads.active)
    }

    @ViewBuilder
    private var statusSection: some View {
        switch downloads.status {
        case .starting:
            HStack(spacing: 10) { ProgressView(); Text("Starting…") }
        case .downloading(let fraction, let eta):
            VStack(alignment: .leading, spacing: 6) {
                if let t = downloads.job?.title { Text(t).font(.caption).lineLimit(1) }
                ProgressView(value: fraction)
                HStack {
                    Text("\(Int(fraction * 100))%")
                    if let eta { Text("· \(formatEta(eta)) left").foregroundStyle(.secondary) }
                    Spacer()
                    Button("Cancel", role: .destructive) { downloads.cancel() }
                }
                .font(.callout)
                Text("You can leave the app. The download keeps going in the background.")
                    .font(.caption).foregroundStyle(.secondary)
            }
        case .saving(let message):
            HStack(spacing: 10) { ProgressView(); Text(message) }
        case .done(let file):
            VStack(alignment: .leading, spacing: 8) {
                Text("✅  Saved to \(file.location)").font(.callout)
                HStack {
                    Button("▶  Open") { playFile = file }.buttonStyle(.borderedProminent)
                    ShareLink(item: file.localURL) { Label("Share", systemImage: "square.and.arrow.up") }
                        .buttonStyle(.bordered)
                    Spacer()
                    Button("OK") { downloads.clear() }
                }
            }
            .padding()
            .background(Color.green.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
        case .failed(let message):
            VStack(alignment: .leading, spacing: 8) {
                errorBox(message)
                Button("Dismiss") { downloads.clear() }
            }
        case nil:
            EmptyView()
        }
    }

    private func errorBox(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("⚠️  Something went wrong").font(.subheadline.bold())
            Text(message).font(.callout)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color.red.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
    }

    private func formatEta(_ s: Int) -> String {
        if s >= 3600 { return "\(s / 3600)h \((s % 3600) / 60)m" }
        if s >= 60 { return "\(s / 60)m \(s % 60)s" }
        return "\(s)s"
    }
}

extension SavedFile: Identifiable {
    var id: String { localURL.path }
}
