import Foundation

/// The download choices shown in the app. Mirrors the Android app's list.
enum Quality: String, CaseIterable, Identifiable, Codable {
    case best, p2160, p1440, p1080, p720, p480, p360
    case mp3_320, mp3_256, mp3_192, mp3_128, m4a_256, m4a_192, m4aOriginal

    var id: String { rawValue }

    var label: String {
        switch self {
        case .best: return "Top quality"
        case .p2160: return "4K"
        case .p1440: return "2K"
        case .p1080: return "1080p"
        case .p720: return "720p"
        case .p480: return "480p"
        case .p360: return "360p"
        case .mp3_320: return "MP3 320k"
        case .mp3_256: return "MP3 256k"
        case .mp3_192: return "MP3 192k"
        case .mp3_128: return "MP3 128k"
        case .m4a_256: return "M4A 256k"
        case .m4a_192: return "M4A 192k"
        case .m4aOriginal: return "M4A original"
        }
    }

    var hint: String {
        switch self {
        case .best: return "The best your iPhone can play, up to 8K"
        case .p2160: return "2160p MP4. Large file"
        case .p1440: return "1440p MP4"
        case .p1080: return "Full HD MP4"
        case .p720: return "HD MP4. Good balance of quality and size"
        case .p480: return "MP4. Small file"
        case .p360: return "MP4. Smallest file"
        case .mp3_320: return "Highest MP3 bitrate. Works everywhere"
        case .mp3_256: return "High quality MP3"
        case .mp3_192: return "Good quality MP3, smaller file"
        case .mp3_128: return "Smallest MP3"
        case .m4a_256: return "AAC audio at 256 kbps"
        case .m4a_192: return "AAC audio at 192 kbps"
        case .m4aOriginal: return "YouTube's AAC audio as-is, no re-encoding"
        }
    }

    var audioOnly: Bool { maxHeight == nil && self != .best }

    /// Highest picture height for this choice; nil for Top quality and audio.
    var maxHeight: Int? {
        switch self {
        case .p2160: return 2160
        case .p1440: return 1440
        case .p1080: return 1080
        case .p720: return 720
        case .p480: return 480
        case .p360: return 360
        default: return nil
        }
    }

    var isMP3: Bool { [.mp3_320, .mp3_256, .mp3_192, .mp3_128].contains(self) }

    /// Target bitrate in kbps for re-encoded audio, nil to keep the original.
    var audioKbps: Int? {
        switch self {
        case .mp3_320: return 320
        case .mp3_256, .m4a_256: return 256
        case .mp3_192, .m4a_192: return 192
        case .mp3_128: return 128
        default: return nil
        }
    }

    var fileExtension: String {
        if isMP3 { return "mp3" }
        return audioOnly ? "m4a" : "mp4"
    }

    static let video: [Quality] = [.best, .p2160, .p1440, .p1080, .p720, .p480, .p360]
    static let audio: [Quality] = [.mp3_320, .mp3_256, .mp3_192, .mp3_128, .m4a_256, .m4a_192, .m4aOriginal]

    static func label(forHeight h: Int) -> String {
        switch h {
        case 4320...: return "8K"
        case 2160...: return "4K"
        case 1440...: return "2K"
        default: return "\(h)p"
        }
    }
}
