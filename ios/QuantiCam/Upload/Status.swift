import Foundation

/// What the line on the camera and in Settings says about uploads.
struct UploadStatus: Equatable {
    enum Kind { case ready, sending, waiting, done, trouble }
    let kind: Kind, words: String
}

/// What is known about uploads right now, to be put in words.
struct UploadProgress {
    var problem: String? = nil, waiting = 0
    /// The last try failed for a passing reason, such as a busy server, and it will be tried again.
    var stalled = false
    var online = true, wifiOnly = false, onWifi = true
    var doneToday = 0, lastTime = "", everDone = false

    var status: UploadStatus {
        let photos = waiting == 1 ? "1 photo" : "\(waiting) photos"
        if let problem { return UploadStatus(kind: .trouble, words: problem) }
        if waiting > 0 {
            if !online { return UploadStatus(kind: .waiting, words: "\(photos) waiting for a connection") }
            if wifiOnly && !onWifi { return UploadStatus(kind: .waiting, words: "\(photos) waiting for Wi-Fi") }
            return stalled ? UploadStatus(kind: .waiting, words: "\(photos) waiting to try again") : UploadStatus(kind: .sending, words: "Uploading \(photos)")
        }
        if doneToday > 0 { return UploadStatus(kind: .done, words: doneToday == 1 ? "Uploaded \(lastTime)" : "\(doneToday) uploaded, last \(lastTime)") }
        return everDone ? UploadStatus(kind: .done, words: "Everything is uploaded") : UploadStatus(kind: .ready, words: "Ready to upload")
    }
}
