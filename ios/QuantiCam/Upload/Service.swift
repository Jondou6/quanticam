import Foundation

/// Where photos can go.
enum Cloud: String {
    case dropbox, quantiLink
    var label: String { self == .dropbox ? "Dropbox" : "QuantiLink" }
    var signInWords: String { self == .dropbox ? "Sign in to Dropbox again to keep uploading." : "Your QuantiLink key no longer works. Connect again with a new one." }
}

/// A folder photos can go to. `path` is what the service is told and `shown` is what the person reads; Dropbox's top level
/// has an empty path.
struct Folder: Codable, Hashable {
    let name: String, path: String
    var shown: String
    init(name: String, path: String, shown: String? = nil) { self.name = name; self.path = path; self.shown = shown ?? path }

    /// The folder inside this one for photos with `note` on them, or this one when there is no note.
    func forNote(_ note: String) -> Folder {
        guard let n = Self.name(from: note) else { return self }
        return Folder(name: n, path: "\(path)/\(n)", shown: "\(shown)/\(n)")
    }

    /// A stamp's note as a folder name that Dropbox, Windows and Mac all accept, or nil if nothing of it is left.
    static func name(from note: String) -> String? {
        let bad = CharacterSet(charactersIn: "/\\:*?\"<>|").union(.controlCharacters).union(.whitespacesAndNewlines)
        let n = note.components(separatedBy: bad).filter { !$0.isEmpty }.joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        return n.isEmpty ? nil : n
    }
}

/// Who is signed in, and where their photos go unless they pick another folder.
struct Account: Equatable { let label: String, home: Folder }

/// Why a call failed, sorted by what to do about it.
enum UploadProblem: Error, Equatable {
    /// No connection, or the service is busy: try again later without bothering anyone.
    case tryLater(String)
    /// Access was removed or has run out: nothing works until the person signs in again.
    case signInAgain
    /// The service said no to this one thing, such as a full account or a folder that can't be written to.
    case refused(String)
}

/// A place photos can go: Dropbox or QuantiLink.
protocol UploadService: AnyObject, Sendable {
    func account() async throws -> Account
    /// The folders inside `path`, in order. An empty path is the top.
    func folders(in path: String) async throws -> [Folder]
    func createFolder(in parent: String, name: String) async throws -> Folder
    /// The request that sends one photo. It has to be safe to repeat.
    func uploadRequest(folder: String, name: String, takenAt: Date) async throws -> URLRequest
    /// Sorts an answer to an upload that wasn't a success.
    func problem(status: Int, body: Data) -> UploadProblem
}
