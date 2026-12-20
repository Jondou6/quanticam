import AVFoundation

/// Rescues the video from a recording that was cut off: the app went to the background, a call came in, the camera
/// failed, or QuantiCam was closed or crashed mid-recording.
///
/// Recordings are written in one-second fragments, so the part that reached the disk still plays even when the file was
/// never finished. That part is copied, without re-encoding, into a new and properly closed movie that Photos accepts.
enum Salvage {
    /// Less video than this isn't worth keeping (it is usually a single frame or nothing).
    static let minimumSeconds = 0.5

    /// Where recordings are written while they are being made.
    static var folder: URL { FileManager.default.temporaryDirectory }

    static func recordingURL(began: Date, in dir: URL = folder) -> URL {
        dir.appendingPathComponent("QuantiCam \(CameraModel.name.string(from: began)).mov")
    }

    /// Where a recording Photos refused is kept until it can be saved. Unlike the temporary folder, iOS doesn't clear it.
    static var keptFolder: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("Not yet in Photos", isDirectory: true)
    }

    static let keptMessage = "Photos didn't accept the video, so QuantiCam is keeping it. Allow QuantiCam to add to Photos in Settings and it will be saved the next time you open the app."

    /// Keeps a recording that couldn't be added to Photos, so it is tried again at the next launch. Returns where it is now.
    @discardableResult
    static func keep(_ url: URL, in dir: URL = keptFolder) -> URL {
        guard url.deletingLastPathComponent().standardizedFileURL.path != dir.standardizedFileURL.path else { return url }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let dest = dir.appendingPathComponent(url.lastPathComponent)
        if FileManager.default.fileExists(atPath: dest.path) { try? FileManager.default.removeItem(at: dest) }
        return (try? FileManager.default.moveItem(at: url, to: dest)) != nil ? dest : url
    }

    /// Recordings an earlier run left behind, because it was closed or crashed before it could save them.
    static func leftovers(in dir: URL = folder, except current: URL? = nil) -> [URL] {
        let items = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        return items
            .filter { $0.lastPathComponent.hasPrefix("QuantiCam ") && $0.pathExtension.lowercased() == "mov" }
            .filter { $0.standardizedFileURL.path != current?.standardizedFileURL.path }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    /// Seconds of video in the file, or 0 when it holds no readable video.
    static func videoSeconds(_ url: URL) async -> Double {
        let asset = AVURLAsset(url: url)
        guard let track = try? await asset.loadTracks(withMediaType: .video).first,
              let range = try? await track.load(.timeRange) else { return 0 }
        let s = range.duration.seconds
        return s.isFinite && s > 0 ? s : 0
    }

    /// A new, finished movie holding the usable part of a cut-off recording, or nil when there is no usable video.
    /// The original file is left where it is.
    static func rescue(_ url: URL, into dir: URL = folder.appendingPathComponent("Rescued", isDirectory: true)) async -> URL? {
        guard await videoSeconds(url) >= minimumSeconds else { return nil }
        guard let export = AVAssetExportSession(asset: AVURLAsset(url: url), presetName: AVAssetExportPresetPassthrough) else { return nil }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let out = dir.appendingPathComponent(url.lastPathComponent)
        try? FileManager.default.removeItem(at: out)
        export.outputURL = out
        export.outputFileType = .mov
        await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in export.exportAsynchronously { c.resume() } }
        guard export.status == .completed, await videoSeconds(out) >= minimumSeconds else {
            try? FileManager.default.removeItem(at: out)
            return nil
        }
        return out
    }
}

/// Runs a piece of work at most once, from whichever thread gets there first.
final class Once {
    private let lock = NSLock()
    private var done = false
    func run(_ work: () -> Void) {
        lock.lock(); let first = !done; done = true; lock.unlock()
        if first { work() }
    }
}
