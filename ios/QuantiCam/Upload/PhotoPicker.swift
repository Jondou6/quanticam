import ImageIO
import PhotosUI
import SwiftUI

/// iOS's own photo picker. It runs outside QuantiCam and hands over only the photos the person picks, so no access to the
/// Photos library is asked for.
struct PhotoPicker: UIViewControllerRepresentable {
    let done: ([NSItemProvider]) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var c = PHPickerConfiguration()
        c.filter = .images; c.selectionLimit = 0
        // The photo exactly as it was saved, not converted.
        c.preferredAssetRepresentationMode = .current
        let v = PHPickerViewController(configuration: c)
        v.delegate = context.coordinator
        v.overrideUserInterfaceStyle = .dark
        return v
    }
    func updateUIViewController(_ v: PHPickerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator { picked in dismiss(); done(picked) } }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let done: ([NSItemProvider]) -> Void
        init(done: @escaping ([NSItemProvider]) -> Void) { self.done = done }
        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) { done(results.map(\.itemProvider)) }
    }
}

/// A photo picked for upload, with when it was taken and what to call it.
struct PickedPhoto {
    let data: Data, takenAt: Date, name: String

    /// QuantiCam's own photos are named the way auto-upload names them, so sending one twice leaves one copy. Others keep
    /// the name Photos gives them.
    init(_ data: Data, suggested: String?, ext: String, fallback: Date) {
        self.data = data
        let props = CGImageSourceCreateWithData(data as CFData, nil).flatMap { CGImageSourceCopyPropertiesAtIndex($0, 0, nil) } as? [CFString: Any]
        let exif = props?[kCGImagePropertyExifDictionary] as? [CFString: Any]
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy:MM:dd HH:mm:ss"
        let taken = (exif?[kCGImagePropertyExifDateTimeOriginal] as? String).flatMap(f.date)
        takenAt = taken ?? fallback
        let e = ext.isEmpty || ext.lowercased() == "jpeg" ? "jpg" : ext
        // Looked for in the file's header itself, because iOS can leave the Software tag out of the details it reports.
        let ours = data.prefix(1 << 16).range(of: Data("QuantiCam".utf8)) != nil
        let own = suggested.map { $0.replacingOccurrences(of: "/", with: "-") }
        if let own, own.hasPrefix("QuantiCam ") { name = "\(own).\(e)" }
        else if taken != nil, ours { name = AutoUpload.name(takenAt) }
        else { name = "\(own ?? "Photo \(CameraModel.name.string(from: takenAt))").\(e)" }
    }

    /// Nil when Photos can't hand it over, such as one that is only in iCloud while there is no connection.
    static func load(_ p: NSItemProvider) async -> PickedPhoto? {
        let suggested = p.suggestedName
        return await withCheckedContinuation { done in
            p.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { url, _ in
                // The file goes away when this returns, so it is read here.
                guard let url, let data = try? Data(contentsOf: url) else { done.resume(returning: nil); return }
                let made = (try? url.resourceValues(forKeys: [.creationDateKey]))?.creationDate
                done.resume(returning: PickedPhoto(data, suggested: suggested, ext: url.pathExtension, fallback: made ?? Date()))
            }
        }
    }
}
