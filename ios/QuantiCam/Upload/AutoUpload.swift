import AuthenticationServices
import Combine
import Network
import UIKit

/// Auto-upload: when it is on, every photo also goes to a folder the person picked, on Dropbox or QuantiLink. Off until
/// they sign in to one of them. Signed in, they can also send photos by hand, whether it is on or off.
///
/// Uploads run in a background URLSession, so iOS carries on sending after QuantiCam is closed and waits by itself for a
/// connection. A failed upload never costs a photo: the copy stays queued, and the photo is in the Photos library anyway.
@MainActor
final class AutoUpload: NSObject, ObservableObject {
    static let shared = AutoUpload(demo: ProcessInfo.processInfo.arguments.contains("-demo-upload"))

    /// The public Dropbox app key, from dropbox.com/developers/apps. Empty leaves Dropbox out of the app.
    static let appKey = "zl0kmjc0snr1rhf"

    let dropboxOffered: Bool
    @Published private(set) var cloud = Cloud.dropbox { didSet { d.set(cloud.rawValue, forKey: "upload.cloud") } }
    @Published private(set) var on = false { didSet { d.set(on, forKey: "upload.on") } }
    @Published private(set) var wifiOnly = false { didSet { d.set(wifiOnly, forKey: "upload.wifiOnly") } }
    /// The signed-in account's email, or nil when signed out.
    @Published private(set) var account: String? { didSet { d.set(account, forKey: "upload.account") } }
    @Published private(set) var folder: Folder? { didSet { d.set(try? JSONEncoder().encode(folder), forKey: "upload.folder") } }
    /// Photos with a note on them go in a folder of that name inside `folder`. Dropbox only: QuantiLink's folders are ids.
    @Published var byNote = false { didSet { d.set(byNote, forKey: "upload.byNote") } }
    /// The photo just taken, while it hasn't been sent, for sending it by hand. Kept only until the app closes.
    @Published private(set) var unsent: (jpeg: Data, at: Date)?
    /// How many picked photos the Photos library couldn't hand over.
    @Published var missed = 0
    /// Something was sent by hand since the app opened, so the screens say how it went even while auto-upload is off.
    @Published private(set) var sentByHand = false
    @Published private(set) var signingIn = false
    @Published private(set) var waiting = 0
    /// Something the person needs to know or fix, in words for the screen.
    @Published private(set) var problem: String? { didSet { d.set(problem, forKey: "upload.problem") } }

    /// The last try failed for a passing reason, such as a busy server.
    @Published private var stalled = false
    @Published private var online = true
    @Published private var onWifi = true
    @Published private var doneToday = 0 { didSet { d.set(doneToday, forKey: "upload.doneToday") } }
    @Published private var lastDone: Date? { didSet { d.set(lastDone, forKey: "upload.lastDone") } }
    /// Follows the connection, only to say why photos are waiting. iOS decides by itself when to send.
    private let connection = NWPathMonitor()

    /// Where a photo with `note` on it goes.
    private func target(_ note: String) -> Folder? { byNote && cloud == .dropbox ? folder?.forNote(note) : folder }

    /// Whether the camera has anything to say about uploads.
    var showing: Bool { account != nil && (on || unsent != nil || sentByHand || waiting > 0 || problem != nil) }
    /// True when the camera should offer to send the photo just taken.
    var offersLast: Bool { unsent != nil && waiting == 0 && problem == nil }

    /// Where photos go now, in full, such as "Dropbox / QuantiCam / 12 Main St".
    var place: String? {
        target(Prefs.shared.stamp.note).map { f in ([cloud.label] + f.shown.split(separator: "/").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }).joined(separator: " / ") }
    }

    /// How uploads are going, in words for the camera and Settings.
    var status: UploadStatus {
        let today = lastDone.map(Calendar.current.isDateInToday) ?? false
        return UploadProgress(problem: problem, waiting: waiting, stalled: stalled, online: online, wifiOnly: wifiOnly, onWifi: onWifi, doneToday: today ? doneToday : 0,
                              lastTime: today ? lastDone!.formatted(date: .omitted, time: .shortened) : "", everDone: lastDone != nil).status
    }
    /// True when pressing "Try again" can help.
    var canRetry: Bool { !signInNeeded && waiting > 0 && (problem != nil || stalled) }

    /// iOS hands this over when it wakes the app because background uploads finished.
    var wokenDone: (() -> Void)?

    /// The service in use, for browsing its folders.
    var service: any UploadService { cloud == .quantiLink ? quantiLink : dropbox }
    /// True when `problem` is that the sign-in no longer works.
    var signInNeeded: Bool { account != nil && problem == cloud.signInWords }

    private let dropbox: Dropbox
    private var quantiLink: QuantiLink
    private let store: TokenStore
    /// For QuantiLink's short calls. The demo answers them inside the app.
    private let calls: URLSession
    private let d: UserDefaults
    private let queue: UploadQueue
    private var session: URLSession!
    private var answers: [Int: Data] = [:]
    /// How many times in a row a photo has failed, to wait longer each time.
    private var tries: [String: Int] = [:]
    /// Photos the service refused; tried again the next time the app is opened, not in a loop.
    private var held: Set<String> = []
    private var pumping = false, pumpAgain = false
    private var signIn: ASWebAuthenticationSession?

    private init(demo: Bool) {
        let config: URLSessionConfiguration
        if demo {
            d = UserDefaults(suiteName: "demo-upload")!; d.removePersistentDomain(forName: "demo-upload")
            queue = UploadQueue(dir: FileManager.default.temporaryDirectory.appendingPathComponent("demo-upload")); queue.clear()
            config = .ephemeral; config.protocolClasses = [DemoService.self]
            store = MemoryStore(["refresh": "demo"]); calls = URLSession(configuration: config)
            dropbox = Dropbox(appKey: "demo", store: store, session: calls)
        } else {
            d = .standard; queue = .standard
            store = Keychain(); calls = URLSession(configuration: .ephemeral)
            dropbox = Dropbox(appKey: Self.appKey, store: store)
            config = .background(withIdentifier: "com.quantisheet.quanticam.uploads")
            config.sessionSendsLaunchEvents = true; config.isDiscretionary = false
        }
        config.httpMaximumConnectionsPerHost = 1
        dropboxOffered = demo || !Self.appKey.isEmpty
        quantiLink = QuantiLink(server: store.get("quantilink.server") ?? QuantiLink.home, key: store.get("quantilink.key") ?? "", session: calls)
        super.init()
        cloud = d.string(forKey: "upload.cloud").flatMap { Cloud(rawValue: $0) } ?? .dropbox
        on = d.bool(forKey: "upload.on"); wifiOnly = d.bool(forKey: "upload.wifiOnly"); account = d.string(forKey: "upload.account")
        folder = d.data(forKey: "upload.folder").flatMap { try? JSONDecoder().decode(Folder.self, from: $0) }
        byNote = d.object(forKey: "upload.byNote") as? Bool ?? (cloud == .dropbox && folder?.name == "QuantiCam")
        problem = d.string(forKey: "upload.problem"); waiting = ready().count
        doneToday = d.integer(forKey: "upload.doneToday"); lastDone = d.object(forKey: "upload.lastDone") as? Date
        if demo { account = "jobs@example.com"; folder = Folder(name: "QuantiCam", path: "/QuantiCam"); on = true; byNote = true }
        session = URLSession(configuration: config, delegate: self, delegateQueue: .main)
        guard !demo else { return }
        connection.pathUpdateHandler = { [weak self] p in
            let online = p.status == .satisfied, cheap = !p.usesInterfaceType(.cellular)
            Task { @MainActor in self?.online = online; self?.onWifi = cheap }
        }
        connection.start(queue: .global(qos: .utility))
    }

    // MARK: Settings

    /// Turning it off holds back photos still waiting, except ones sent by hand.
    func turn(_ v: Bool) { on = v; waiting = ready().count; if v { opened() } else { stopSending { self.pump() } } }
    func setWifiOnly(_ v: Bool) { wifiOnly = v; stopSending { self.pump() } }
    /// The person walked to this very folder, so photos go right there until they ask for a folder for each note again.
    func choose(_ f: Folder) { folder = f; byNote = false }
    /// The photos that may go now.
    private func ready() -> [Waiting] { queue.all().filter { on || $0.byHand == true } }

    // MARK: Sign-in

    /// Opens Dropbox's own sign-in page. QuantiCam only gets a code back, never the password.
    func startSignIn() {
        let verifier = Dropbox.secret(), state = Dropbox.secret(), scheme = "db-" + Self.appKey, redirect = scheme + "://oauth"
        problem = nil
        let s = ASWebAuthenticationSession(url: Dropbox.signInPage(appKey: Self.appKey, verifier: verifier, state: state, redirect: redirect), callbackURLScheme: scheme) { url, _ in
            Task { @MainActor in
                self.signIn = nil
                let q = url.flatMap { URLComponents(url: $0, resolvingAgainstBaseURL: false)?.queryItems } ?? []
                // No code means the person pressed Cancel.
                guard q.first(where: { $0.name == "state" })?.value == state, let code = q.first(where: { $0.name == "code" })?.value else { return }
                await self.finishSignIn(code: code, verifier: verifier, redirect: redirect)
            }
        }
        s.presentationContextProvider = self
        signIn = s
        s.start()
    }

    private func finishSignIn(code: String, verifier: String, redirect: String) async {
        signingIn = true; defer { signingIn = false }
        do {
            try await dropbox.finishSignIn(code: code, verifier: verifier, redirect: redirect)
            let a = try await dropbox.account()
            connected(.dropbox, a)
        } catch {
            if case UploadProblem.tryLater = error { problem = "Couldn't reach Dropbox. Check the connection and sign in again." }
            else { problem = "Dropbox sign-in didn't finish. Try again." }
        }
    }

    /// Connects to QuantiLink with a key the person made there. Returns what went wrong, or nil.
    func connectQuantiLink(address: String, key: String) async -> String? {
        guard let server = QuantiLink.address(address) else { return "That isn't a web address QuantiCam can use. It should look like consensusportal.com." }
        let tidy = key.filter { !$0.isWhitespace }
        guard tidy.unicodeScalars.allSatisfy({ (0x21...0x7E).contains($0.value) }) else { return "That key has characters a QuantiLink key can't have. Copy it again." }
        signingIn = true; defer { signingIn = false }
        do {
            let q = QuantiLink(server: server, key: tidy, session: calls), a = try await q.account()
            store.set("quantilink.server", server); store.set("quantilink.key", tidy)
            quantiLink = q
            connected(.quantiLink, Account(label: a.label, home: Folder(name: a.home.name, path: a.home.path, shown: a.home.name)))
            return nil
        } catch {
            switch error as? UploadProblem {
            case .refused(let words), .tryLater(let words): return words
            default: return "QuantiLink didn't accept that key. Check that you copied all of it."
            }
        }
    }

    private func connected(_ to: Cloud, _ a: Account) {
        // Photos left over from another account must not land in this one.
        if cloud != to || (account != nil && account != a.label) { stopSending(); queue.clear(); folder = nil }
        cloud = to; account = a.label
        if folder == nil { folder = a.home; byNote = to == .dropbox }
        problem = nil; turn(true)
    }

    /// Signs out and forgets what was waiting. The photos themselves stay in the Photos library.
    func signOut() {
        turn(false); queue.clear()
        account = nil; folder = nil; byNote = false; sentByHand = false; wifiOnly = false; problem = nil; waiting = 0; tries = [:]; held = []
        stalled = false; doneToday = 0; lastDone = nil
        if cloud == .dropbox { Task { await dropbox.signOut() } } else {
            store.set("quantilink.key", nil); store.set("quantilink.server", nil)
            quantiLink = QuantiLink(server: QuantiLink.home, key: "", session: calls)
        }
    }

    // MARK: Sending

    /// Called with each finished photo and the note that was on it. It is lined up even if Photos refused it, so it still
    /// exists somewhere.
    nonisolated static func photoTaken(_ jpeg: Data, at: Date, note: String) { Task { @MainActor in await shared.taken(jpeg, at: at, note: note) } }

    private func taken(_ jpeg: Data, at: Date, note: String) async {
        guard on, account != nil, let f = target(note) else { unsent = (jpeg, at); return }
        unsent = nil
        await lineUp(jpeg, Waiting(name: Self.name(at), takenAt: at, folder: f.path))
    }

    nonisolated static func name(_ at: Date) -> String { "QuantiCam \(CameraModel.name.string(from: at)).jpg" }

    private func lineUp(_ jpeg: Data, _ w: Waiting) async {
        let q = queue, who = account
        let task = UIApplication.shared.beginBackgroundTask(withName: "Line up a photo for upload")
        defer { UIApplication.shared.endBackgroundTask(task) }
        let ok = await Task.detached { (try? q.add(w, jpeg: jpeg)) != nil }.value
        // Signing out meanwhile calls it off.
        guard account == who else { q.remove(w); return }
        if ok { waiting = ready().count; pump() } else { problem = "A photo couldn't be lined up for upload. It's in your Photos library." }
    }

    /// Sends the photo just taken to where photos go now.
    func sendLast() {
        guard account != nil, let p = unsent, let f = target(Prefs.shared.stamp.note) else { return }
        unsent = nil; sentByHand = true
        Task { await lineUp(p.jpeg, Waiting(name: Self.name(p.at), takenAt: p.at, folder: f.path, byHand: true)) }
    }

    /// Sends photos the person picked to where photos go now. iOS's picker hands over only those, one at a time, so
    /// QuantiCam still can't look through the Photos library.
    func send(_ picked: [NSItemProvider]) {
        guard let who = account, !picked.isEmpty, let f = target(Prefs.shared.stamp.note) else { return }
        sentByHand = true; missed = 0
        let bg = UIApplication.shared.beginBackgroundTask(withName: "Line up picked photos")
        Task {
            var lost = 0
            for p in picked {
                let got = await PickedPhoto.load(p)
                guard account == who else { break }
                if let got { await lineUp(got.data, Waiting(name: got.name, takenAt: got.takenAt, folder: f.path, byHand: true)) } else { lost += 1 }
            }
            missed = lost
            UIApplication.shared.endBackgroundTask(bg)
        }
    }

    /// The app came to the front (or was woken): give everything another try right away.
    func opened() { held = []; tries = [:]; stalled = false; pump() }

    /// The person pressed "Try again": start over now instead of when iOS next gets to it.
    func retry() { problem = nil; stopSending { self.opened() } }

    private func stopSending(then: (() -> Void)? = nil) {
        guard session != nil else { return }
        session.getAllTasks { t in t.forEach { $0.cancel() }; DispatchQueue.main.async { then?() } }
    }

    /// Hands every waiting photo that isn't already on its way to iOS.
    private func pump() {
        guard account != nil else { return }
        if pumping { pumpAgain = true; return }
        pumping = true
        let bg = UIApplication.shared.beginBackgroundTask(withName: "Start uploads")
        Task {
            repeat {
                pumpAgain = false
                let going = Set(await session.allTasks.filter { $0.state == .running || $0.state == .suspended }.compactMap(\.taskDescription))
                for w in ready() where !going.contains(w.id) && !held.contains(w.id) {
                    guard FileManager.default.fileExists(atPath: queue.photo(w).path) else { queue.remove(w); continue }
                    do {
                        var r = try await service.uploadRequest(folder: w.folder, name: w.name, takenAt: w.takenAt)
                        guard account != nil, on || w.byHand == true else { break }
                        r.allowsCellularAccess = !wifiOnly
                        let t = session.uploadTask(with: r, fromFile: queue.photo(w))
                        t.taskDescription = w.id
                        if let n = tries[w.id], n > 1 { t.earliestBeginDate = Date().addingTimeInterval(min(30 * pow(2, Double(n - 2)), 3600)) }
                        t.resume()
                    } catch {
                        if (error as? UploadProblem) == .signInAgain { problem = cloud.signInWords }
                        break
                    }
                }
                waiting = ready().count
            } while pumpAgain
            pumping = false
            UIApplication.shared.endBackgroundTask(bg)
        }
    }

    private func finished(_ task: URLSessionTask, _ error: Error?) {
        let body = answers.removeValue(forKey: task.taskIdentifier) ?? Data()
        guard let id = task.taskDescription, let w = queue.all().first(where: { $0.id == id }) else { return }
        if (error as? URLError)?.code == .cancelled { return }
        let status = (task.response as? HTTPURLResponse)?.statusCode ?? 0
        if error == nil && status == 200 {
            queue.remove(w); tries[id] = nil; stalled = false
            doneToday = (lastDone.map(Calendar.current.isDateInToday) ?? false) ? doneToday + 1 : 1; lastDone = Date()
            waiting = ready().count
            if held.isEmpty { problem = nil }
            return
        }
        tries[id, default: 0] += 1
        guard error == nil else { stalled = true; pump(); return }
        switch service.problem(status: status, body: body) {
        case .refused(let words) where cloud != .dropbox || status != 422: held.insert(id); problem = words
        case .tryLater: stalled = true; pump()
        // A QuantiLink key can't be renewed, only replaced, so the photo waits for the person.
        case .signInAgain where cloud == .quantiLink: held.insert(id); problem = cloud.signInWords
        default:
            // Dropbox: the access token ran out while the photo waited, or (422) the person's team changed: renew and send again.
            Task { await dropbox.accessRanOut(); if status == 422 { _ = try? await dropbox.account() }; pump() }
        }
    }
}

extension AutoUpload: URLSessionDataDelegate {
    // The session's delegate queue is the main queue.
    nonisolated func urlSession(_ s: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        MainActor.assumeIsolated { answers[dataTask.taskIdentifier, default: Data()].append(data) }
    }
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        MainActor.assumeIsolated { finished(task, error) }
    }
    nonisolated func urlSessionDidFinishEvents(forBackgroundURLSession s: URLSession) {
        MainActor.assumeIsolated { wokenDone?(); wokenDone = nil }
    }
}

extension AutoUpload: ASWebAuthenticationPresentationContextProviding {
    nonisolated func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        MainActor.assumeIsolated {
            UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first ?? ASPresentationAnchor()
        }
    }
}

/// Lets iOS wake QuantiCam when uploads finish in the background.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        AutoUpload.shared.wokenDone = completionHandler
    }
}

/// A pretend Dropbox and QuantiLink inside the app for the simulator tour (`-demo-upload`), so the screens can be seen
/// without an account.
final class DemoService: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let s = request.httpBodyStream, request.url!.host == Dropbox.api.host {
            s.open(); defer { s.close() }
            var buf = [UInt8](repeating: 0, count: 4096)
            while case let n = s.read(&buf, maxLength: buf.count), n > 0 { body.append(buf, count: n) }
        }
        let path = ((try? JSONSerialization.jsonObject(with: body)) as? [String: Any])?["path"] as? String ?? ""
        let answer: [String: Any]
        var status = 200
        switch request.url!.path {
        case "/oauth2/token": answer = ["access_token": "demo", "expires_in": 14400]
        case "/2/files/list_folder": answer = ["has_more": false, "entries": (path.isEmpty ? ["Jobs", "Office", "QuantiCam", "Scans"] : []).map { [".tag": "folder", "name": $0, "path_display": "/" + $0] }]
        case "/2/files/create_folder_v2": answer = ["metadata": ["name": (path as NSString).lastPathComponent, "path_display": path]]
        case let p where p.hasPrefix("/api/v1") && request.value(forHTTPHeaderField: "Authorization") != "Bearer qlt_demo": status = 401; answer = ["error": "Not signed in"]
        case "/api/v1/me": answer = ["email": "ann@example.com"]
        case "/api/v1/destinations": answer = ["destinations": ["My files", "Jobs", "Office"].map { ["id": $0, "name": $0, "canUpload": true] as [String: Any] }]
        case "/api/v1/folders":
            let inside: [String] = request.url!.query == "space=Jobs" ? ["12 Main St", "40 Oak Ave"] : []
            answer = ["folders": inside.map { ["id": $0.filter(\.isNumber), "name": $0] }]
        default: answer = [:]
        }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: try! JSONSerialization.data(withJSONObject: answer))
        client?.urlProtocolDidFinishLoading(self)
    }
}
