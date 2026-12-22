import Foundation
import UniformTypeIdentifiers

/// QuantiLink through its integration API (v1). A person connects with an access key they make in QuantiLink, so uploads
/// are theirs in the audit log, folder permissions apply, and revoking the key there cuts QuantiCam off.
///
/// A folder's path here is "space" or "space/folder" in QuantiLink's own ids, so renaming a folder doesn't break uploads.
final class QuantiLink: UploadService {
    static let home = "https://consensusportal.com"
    /// What QuantiLink calls a person's own space.
    private static let mine = "My files"

    private let server: String, key: String
    private let session: URLSession

    init(server: String, key: String, session: URLSession = URLSession(configuration: .ephemeral)) {
        self.server = server; self.key = key; self.session = session
    }

    /// Tidies a typed address to "https://host", or nil if it can't be one. The key is only ever sent over https.
    static func address(_ typed: String) -> String? {
        let t = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let c = URLComponents(string: t.contains("://") ? t : "https://" + t), c.scheme?.lowercased() == "https", c.user == nil, c.password == nil,
              let host = c.host?.lowercased(), !host.isEmpty, host.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "." || $0 == "-") }) else { return nil }
        return "https://" + host + (c.port.map { ":\($0)" } ?? "")
    }

    func account() async throws -> Account {
        let label = try await call(request("GET", "/api/v1/me"))["email"] as? String ?? "QuantiLink"
        let places = try await folders(in: "")
        guard let home = places.first(where: { $0.name == Self.mine }) ?? places.first else { throw UploadProblem.refused("This QuantiLink account has no folder you can add files to.") }
        return Account(label: label, home: home)
    }

    func folders(in path: String) async throws -> [Folder] {
        if path.isEmpty {
            let all = try await call(request("GET", "/api/v1/destinations"))["destinations"] as? [[String: Any]] ?? []
            return all.filter { $0["canUpload"] as? Bool == true }.compactMap { Self.folder($0, in: "") }
        }
        let all = try await call(request("GET", "/api/v1/folders?" + Self.place(path)))["folders"] as? [[String: Any]] ?? []
        return all.compactMap { Self.folder($0, in: Self.split(path).space + "/") }.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    func createFolder(in parent: String, name: String) async throws -> Folder {
        let (space, inside) = Self.split(parent)
        let args: [Any] = [space, inside.map { $0 as Any } ?? NSNull(), name]
        var r = request("POST", "/api/rpc")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = try? JSONSerialization.data(withJSONObject: ["method": "createFolder", "args": args] as [String: Any])
        guard let made = try await call(r)["result"] as? [String: Any], let f = Self.folder(made, in: space + "/") else { throw UploadProblem.tryLater(Self.unreadable) }
        return f
    }

    /// Sending the same photo twice leaves one copy: QuantiLink compares the contents, so it is safe to try again.
    func uploadRequest(folder: String, name: String, takenAt: Date) async throws -> URLRequest {
        var r = request("POST", "/api/v1/files?" + Self.place(folder) + "&" + Dropbox.form([("path", name)]))
        // A photo picked by hand can be another kind, such as HEIC.
        r.setValue(UTType(filenameExtension: (name as NSString).pathExtension)?.preferredMIMEType ?? "image/jpeg", forHTTPHeaderField: "Content-Type")
        return r
    }

    /// QuantiLink writes its errors to be shown to people as they are.
    func problem(status: Int, body: Data) -> UploadProblem {
        let said = String((((try? JSONSerialization.jsonObject(with: body)) as? [String: Any])?["error"] as? String ?? "").prefix(160))
        if status == 401 { return .signInAgain }
        if status == 507 { return .refused(said.isEmpty ? "Your QuantiLink storage is full." : said) }
        if status == 429 || status >= 500 { return .tryLater("QuantiLink is busy.") }
        return .refused(said.isEmpty ? "That address didn't answer like QuantiLink (\(status))." : said)
    }

    // MARK: Plumbing

    private static let unreadable = "QuantiLink sent an answer QuantiCam couldn't read."

    private func request(_ method: String, _ path: String) -> URLRequest {
        // The address was checked when it was typed, and everything after it is encoded, so this is always a URL.
        var r = URLRequest(url: URL(string: server + path)!)
        r.httpMethod = method
        r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue("QuantiCam", forHTTPHeaderField: "X-QuantiLink-Source")
        return r
    }

    private func call(_ r: URLRequest) async throws -> [String: Any] {
        let data: Data, status: Int
        do {
            let (d, resp) = try await session.data(for: r, delegate: StayPut())
            data = d; status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        } catch { throw UploadProblem.tryLater("No connection to QuantiLink.") }
        guard status == 200 else { throw problem(status: status, body: data) }
        guard let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { throw UploadProblem.tryLater(Self.unreadable) }
        return j
    }

    private static func split(_ path: String) -> (space: String, inside: String?) {
        let p = path.split(separator: "/", maxSplits: 1).map(String.init)
        return (p.first ?? "", p.count > 1 ? p[1] : nil)
    }
    private static func place(_ path: String) -> String {
        let (space, inside) = split(path)
        return Dropbox.form([("space", space)] + (inside.map { [("parent", $0)] } ?? []))
    }
    private static func folder(_ j: [String: Any], in space: String) -> Folder? {
        guard let id = j["id"] as? String, let name = j["name"] as? String else { return nil }
        return Folder(name: name, path: space + id)
    }
}

/// Doesn't follow an address that sends QuantiCam elsewhere, so the key only goes where the person typed.
private final class StayPut: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
