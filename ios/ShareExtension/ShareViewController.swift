import UIKit
import UniformTypeIdentifiers

/// "Share › YT Downloader": takes the YouTube link and opens the app with it.
@objc(ShareViewController)
final class ShareViewController: UIViewController {

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
        Task { await handle() }
    }

    private func handle() async {
        let link = await findLink()
        guard let link,
              let encoded = link.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&=?"))),
              let appURL = URL(string: "ytdl://open?url=\(encoded)") else {
            done()
            return
        }
        // Also copy it, so "Paste" in the app works if iOS blocks opening the app from here.
        UIPasteboard.general.string = link
        openApp(appURL)
        try? await Task.sleep(nanoseconds: 300_000_000)
        done()
    }

    private func findLink() async -> String? {
        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        for item in items {
            for provider in item.attachments ?? [] {
                if provider.hasItemConformingToTypeIdentifier(UTType.url.identifier),
                   let url = try? await provider.loadItem(forTypeIdentifier: UTType.url.identifier) as? URL {
                    return url.absoluteString
                }
                if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier),
                   let text = try? await provider.loadItem(forTypeIdentifier: UTType.plainText.identifier) as? String,
                   let link = Self.youtubeLink(in: text) {
                    return link
                }
            }
            if let text = item.attributedContentText?.string, let link = Self.youtubeLink(in: text) { return link }
        }
        return nil
    }

    private static func youtubeLink(in text: String) -> String? {
        let pattern = #"https?://(www\.|m\.|music\.)?(youtube\.com|youtu\.be)/[^\s]+"#
        guard let r = text.range(of: pattern, options: .regularExpression) else { return nil }
        return String(text[r])
    }

    /// Extensions can't call UIApplication.open directly, so walk the responder chain to the app object.
    private func openApp(_ url: URL) {
        let selector = NSSelectorFromString("openURL:options:completionHandler:")
        var responder: UIResponder? = self
        while let r = responder {
            if r.responds(to: selector), let imp = r.method(for: selector) {
                typealias OpenFn = @convention(c) (AnyObject, Selector, NSURL, NSDictionary, AnyObject?) -> Void
                let open = unsafeBitCast(imp, to: OpenFn.self)
                open(r, selector, url as NSURL, NSDictionary(), nil)
                return
            }
            responder = r.next
        }
    }

    private func done() {
        extensionContext?.completeRequest(returningItems: nil)
    }
}
