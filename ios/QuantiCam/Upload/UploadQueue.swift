import Foundation

/// A photo waiting to go up. The folder is fixed when the photo is taken, so changing it later moves only new photos.
struct Waiting: Codable, Equatable { var id = UUID().uuidString; let name: String, takenAt: Date, folder: String }

/// The photos still to send, each a copy on disk with a note beside it, so they survive the app closing and the phone
/// restarting. QuantiCam can't read the Photos library back (it only asks to add), hence the copy. It is removed once sent.
struct UploadQueue {
    let dir: URL

    static var standard: UploadQueue {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return UploadQueue(dir: base.appendingPathComponent("Waiting to upload", isDirectory: true))
    }

    func photo(_ w: Waiting) -> URL { dir.appendingPathComponent(w.id + ".jpg") }
    private func note(_ w: Waiting) -> URL { dir.appendingPathComponent(w.id + ".json") }

    /// The note goes last: a photo counts as waiting only once it is whole on disk.
    func add(_ w: Waiting, jpeg: Data) throws {
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var d = dir; var v = URLResourceValues(); v.isExcludedFromBackup = true; try? d.setResourceValues(v)
        try jpeg.write(to: photo(w), options: .atomic)
        try JSONEncoder().encode(w).write(to: note(w), options: .atomic)
    }

    /// Oldest first.
    func all() -> [Waiting] {
        let files = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        return files.filter { $0.pathExtension == "json" }
            .compactMap { try? JSONDecoder().decode(Waiting.self, from: Data(contentsOf: $0)) }
            .sorted { $0.takenAt < $1.takenAt }
    }

    func remove(_ w: Waiting) { for u in [note(w), photo(w)] { try? FileManager.default.removeItem(at: u) } }
    func clear() { try? FileManager.default.removeItem(at: dir) }
}
