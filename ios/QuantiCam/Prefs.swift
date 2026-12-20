import Foundation
import Combine

enum Flash: String, CaseIterable, Codable { case off, auto, on }
enum Quality: String, CaseIterable, Codable, Identifiable {
    case hd, fhd, uhd
    var id: String { rawValue }
    var label: String { switch self { case .hd: "720p"; case .fhd: "1080p"; case .uhd: "4K" } }
}
enum Mode: String, Codable { case photo, video }

/// Everything QuantiCam remembers between launches. Changes save straight away.
final class Prefs: ObservableObject {
    static let shared = Prefs()
    private let d = UserDefaults.standard

    @Published var stamp: Stamp { didSet { if let data = try? JSONEncoder().encode(stamp) { d.set(data, forKey: "stamp") } } }
    @Published var mic: Bool { didSet { d.set(mic, forKey: "mic") } }
    @Published var grid: Bool { didSet { d.set(grid, forKey: "grid") } }
    @Published var flash: Flash { didSet { d.set(flash.rawValue, forKey: "flash") } }
    @Published var quality: Quality { didSet { d.set(quality.rawValue, forKey: "quality") } }
    @Published var front: Bool { didSet { d.set(front, forKey: "front") } }
    @Published var mode: Mode { didSet { d.set(mode.rawValue, forKey: "mode") } }

    private init() {
        stamp = (d.data(forKey: "stamp").flatMap { try? JSONDecoder().decode(Stamp.self, from: $0) }) ?? Stamp()
        mic = d.object(forKey: "mic") as? Bool ?? true
        grid = d.bool(forKey: "grid")
        flash = Flash(rawValue: d.string(forKey: "flash") ?? "") ?? .off
        quality = Quality(rawValue: d.string(forKey: "quality") ?? "") ?? .fhd
        front = d.bool(forKey: "front")
        mode = Mode(rawValue: d.string(forKey: "mode") ?? "") ?? .photo
    }
}
