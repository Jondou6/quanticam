import CryptoKit
import Foundation

/// A folder on Dropbox. The top level has an empty path.
struct Folder: Codable, Hashable { let name: String, path: String }

/// Who is signed in, and where their photos go unless they pick another folder.
struct Account: Equatable { let label: String, home: Folder }

/// Why a call failed, sorted by what to do about it.
enum UploadProblem: Error, Equatable {
    /// No connection, or Dropbox is busy: try again later without bothering anyone.
    case tryLater(String)
    /// Access was removed or has run out: nothing works until the person signs in again.
    case signInAgain
    /// Dropbox said no to this one thing, such as a full account or a folder that can't be written to.
    case refused(String)

    static let signInWords = "Sign in to Dropbox again to keep uploading."
    var words: String { switch self { case .tryLater(let s), .refused(let s): s; case .signInAgain: Self.signInWords } }

    /// Sorts an answer that wasn't a success. 401 is for the caller: it may only mean the access token ran out.
    static func from(status: Int, body: Data) -> UploadProblem {
        let why = ((try? JSONSerialization.jsonObject(with: body)) as? [String: Any])?["error_summary"] as? String ?? ""
        func says(_ words: String...) -> Bool { words.contains { why.contains($0) } }
        if status == 429 || status >= 500 || says("too_many_write_operations", "too_many_requests") { return .tryLater("Dropbox is busy.") }
        if status == 401 { return says("missing_scope") ? .refused("Dropbox didn't give QuantiCam permission for this.") : .signInAgain }
        if says("insufficient_space") { return .refused("Your Dropbox is full.") }
        if says("no_write_permission", "access_denied", "team_folder") { return .refused("You can't add files to that Dropbox folder.") }
        if says("not_found") { return .refused("That Dropbox folder is gone.") }
        if says("conflict") { return .refused("Something with that name is already there.") }
        if says("malformed_path", "disallowed_name") { return .refused("Dropbox doesn't allow that folder name.") }
        return .refused("Dropbox didn't accept this (\(status)).")
    }
}

/// Where the sign-in is kept between launches.
protocol TokenStore: AnyObject {
    func get(_ key: String) -> String?
    func set(_ key: String, _ value: String?)
}

/// Dropbox's HTTP API, only the calls QuantiCam needs. Sign-in happens on Dropbox's own page (OAuth with PKCE), so
/// QuantiCam never sees a password and the app holds no secret: the app key is public by design.
actor Dropbox {
    static let api = URL(string: "https://api.dropboxapi.com")!
    static let content = URL(string: "https://content.dropboxapi.com")!

    private let appKey: String
    private let store: TokenStore
    private let session: URLSession
    private var accessUntil = Date.distantPast

    init(appKey: String, store: TokenStore, session: URLSession = URLSession(configuration: .ephemeral)) {
        self.appKey = appKey; self.store = store; self.session = session
    }

    // MARK: Sign-in

    static func signInPage(appKey: String, verifier: String, state: String, redirect: String) -> URL {
        var c = URLComponents(string: "https://www.dropbox.com/oauth2/authorize")!
        c.percentEncodedQuery = form([("client_id", appKey), ("response_type", "code"), ("code_challenge", challenge(verifier)), ("code_challenge_method", "S256"),
                                      ("token_access_type", "offline"), ("redirect_uri", redirect), ("state", state)])
        return c.url!
    }

    /// Swaps the code from the sign-in page for lasting access.
    func finishSignIn(code: String, verifier: String, redirect: String) async throws {
        let j = try await token([("grant_type", "authorization_code"), ("code", code), ("code_verifier", verifier), ("client_id", appKey), ("redirect_uri", redirect)])
        guard let refresh = j["refresh_token"] as? String else { throw UploadProblem.signInAgain }
        store.set("teamRoot", nil); store.set("refresh", refresh)
    }

    /// Ends QuantiCam's access at Dropbox too, not only on this device. Forgets it here even when offline.
    func signOut() async {
        if store.get("refresh") != nil, let t = try? await accessToken() {
            var r = Self.post(Self.api.appendingPathComponent("2/auth/token/revoke"), json: nil)
            r.setValue("Bearer \(t)", forHTTPHeaderField: "Authorization")
            _ = try? await session.data(for: r)
        }
        for k in ["refresh", "access", "teamRoot"] { store.set(k, nil) }
        accessUntil = .distantPast
    }

    /// Call when Dropbox stops taking the access token, so the next request gets a new one.
    func accessRanOut() { accessUntil = .distantPast }

    private func accessToken() async throws -> String {
        if Date() < accessUntil, let t = store.get("access") { return t }
        guard let refresh = store.get("refresh") else { throw UploadProblem.signInAgain }
        let j = try await token([("grant_type", "refresh_token"), ("refresh_token", refresh), ("client_id", appKey)])
        return j["access_token"] as? String ?? ""
    }

    private func token(_ fields: [(String, String)]) async throws -> [String: Any] {
        var r = URLRequest(url: Self.api.appendingPathComponent("oauth2/token"))
        r.httpMethod = "POST"
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(Self.form(fields).utf8)
        let (data, status) = try await send(r)
        if status == 400 || status == 401 { throw UploadProblem.signInAgain }
        guard status == 200 else { throw UploadProblem.from(status: status, body: data) }
        let j = try Self.object(data)
        guard let access = j["access_token"] as? String else { throw UploadProblem.signInAgain }
        store.set("access", access)
        // A minute early, so a token doesn't run out halfway through an upload.
        accessUntil = Date().addingTimeInterval((j["expires_in"] as? Double ?? 14400) - 60)
        return j
    }

    // MARK: Files

    func account() async throws -> Account {
        let j = try await call("users/get_current_account", nil, withRoot: false)
        let root = j["root_info"] as? [String: Any] ?? [:]
        let rootID = root["root_namespace_id"] as? String, team = rootID != root["home_namespace_id"] as? String
        store.set("teamRoot", team ? rootID : nil)
        // In a team space the person's own folder sits beside the team's, and the top level is often closed to them.
        let home = team ? root["home_path"] as? String ?? "" : ""
        let label = j["email"] as? String ?? (j["name"] as? [String: Any])?["display_name"] as? String ?? "Dropbox"
        return Account(label: label, home: Folder(name: "QuantiCam", path: home + "/QuantiCam"))
    }

    func folders(in path: String) async throws -> [Folder] {
        var out: [Folder] = []
        var page = try await call("files/list_folder", ["path": path, "limit": 1000])
        while true {
            for e in page["entries"] as? [[String: Any]] ?? [] where e[".tag"] as? String == "folder" {
                let name = e["name"] as? String ?? ""
                out.append(Folder(name: name, path: e["path_display"] as? String ?? "\(path)/\(name)"))
            }
            guard page["has_more"] as? Bool == true, let cursor = page["cursor"] as? String else { break }
            page = try await call("files/list_folder/continue", ["cursor": cursor])
        }
        return out.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    func createFolder(in parent: String, name: String) async throws -> Folder {
        let m = try await call("files/create_folder_v2", ["path": "\(parent)/\(name)", "autorename": false])["metadata"] as? [String: Any] ?? [:]
        return Folder(name: m["name"] as? String ?? name, path: m["path_display"] as? String ?? "\(parent)/\(name)")
    }

    /// The request that sends one photo; Dropbox makes the folder if it is missing. Sending the same photo to the same name
    /// twice leaves one copy, so it is safe to repeat. A different photo with that name gets a number added.
    ///
    /// Without a connection the last access token is used even if it has run out: iOS holds the upload until there is a
    /// connection, Dropbox then answers 401, and QuantiCam is woken to renew the token and send it again.
    func uploadRequest(folder: String, name: String, takenAt: Date) async throws -> URLRequest {
        let token: String
        do { token = try await accessToken() } catch UploadProblem.tryLater(let s) {
            guard let old = store.get("access") else { throw UploadProblem.tryLater(s) }
            token = old
        }
        var r = URLRequest(url: Self.content.appendingPathComponent("2/files/upload"))
        r.httpMethod = "POST"
        authorize(&r, token)
        let arg: [String: Any] = ["path": "\(folder)/\(name)", "mode": "add", "autorename": true, "mute": true, "client_modified": Self.utc(takenAt)]
        r.setValue(Self.headerSafe(arg), forHTTPHeaderField: "Dropbox-API-Arg")
        r.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        return r
    }

    // MARK: Plumbing

    private func authorize(_ r: inout URLRequest, _ token: String, withRoot: Bool = true) {
        r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        if withRoot, let root = store.get("teamRoot") { r.setValue(Self.headerSafe([".tag": "root", "root": root]), forHTTPHeaderField: "Dropbox-API-Path-Root") }
    }

    /// Calls the API, once more with a new access token if Dropbox no longer takes the one in hand.
    private func call(_ what: String, _ body: [String: Any]?, withRoot: Bool = true) async throws -> [String: Any] {
        for _ in 0..<2 {
            var r = Self.post(Self.api.appendingPathComponent("2/" + what), json: body)
            authorize(&r, try await accessToken(), withRoot: withRoot)
            let (data, status) = try await send(r)
            if status == 200 { return try Self.object(data) }
            let p = UploadProblem.from(status: status, body: data)
            if p == .signInAgain { accessRanOut(); continue }
            // The person joined or left a team, so the root moved: look it up again.
            if status == 422 && withRoot { _ = try await account(); continue }
            throw p
        }
        throw UploadProblem.signInAgain
    }

    private func send(_ r: URLRequest) async throws -> (Data, Int) {
        do {
            let (d, resp) = try await session.data(for: r)
            return (d, (resp as? HTTPURLResponse)?.statusCode ?? 0)
        } catch { throw UploadProblem.tryLater("No connection to Dropbox.") }
    }

    private static func post(_ url: URL, json: [String: Any]?) -> URLRequest {
        var r = URLRequest(url: url)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = json.flatMap { try? JSONSerialization.data(withJSONObject: $0) } ?? Data("null".utf8)
        return r
    }

    private static func object(_ d: Data) throws -> [String: Any] {
        guard let j = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { throw UploadProblem.tryLater("Dropbox sent an answer QuantiCam couldn't read.") }
        return j
    }

    /// 43 to 128 unguessable characters, as PKCE asks. Also used for the state that ties an answer to its question.
    static func secret() -> String { url64(SymmetricKey(size: .init(bitCount: 384)).withUnsafeBytes { Data($0) }) }
    static func challenge(_ verifier: String) -> String { url64(Data(SHA256.hash(data: Data(verifier.utf8)))) }
    private static func url64(_ d: Data) -> String {
        d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    /// HTTP headers carry plain ASCII only, so other letters go as JSON escapes.
    static func headerSafe(_ o: [String: Any]) -> String {
        let json = (try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys, .withoutEscapingSlashes])).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
        return json.utf16.map { (0x20...0x7E).contains($0) ? String(UnicodeScalar(UInt8($0))) : String(format: "\\u%04x", $0) }.joined()
    }

    static func utc(_ d: Date) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC"); f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss'Z'"
        return f.string(from: d)
    }

    private static func form(_ fields: [(String, String)]) -> String {
        let ok = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        return fields.map { "\($0.0)=\($0.1.addingPercentEncoding(withAllowedCharacters: ok) ?? "")" }.joined(separator: "&")
    }
}
