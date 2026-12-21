import AuthenticationServices
import Combine
import UIKit

/// Auto-upload: when it is on, every photo also goes to a Dropbox folder the person picked. Off until they turn it on and
/// sign in.
///
/// Uploads run in a background URLSession, so iOS carries on sending after QuantiCam is closed and waits by itself for a
/// connection. A failed upload never costs a photo: the copy stays queued, and the photo is in the Photos library anyway.
@MainActor
final class AutoUpload: NSObject, ObservableObject {
    static let shared = AutoUpload(demo: ProcessInfo.processInfo.arguments.contains("-demo-upload"))

    /// The public Dropbox app key, from dropbox.com/developers/apps. Empty leaves auto-upload out of the app.
    static let appKey = "zl0kmjc0snr1rhf"

    let offered: Bool
    @Published private(set) var on = false { didSet { d.set(on, forKey: "upload.on") } }
    @Published private(set) var wifiOnly = false { didSet { d.set(wifiOnly, forKey: "upload.wifiOnly") } }
    /// The signed-in account's email, or nil when signed out.
    @Published private(set) var account: String? { didSet { d.set(account, forKey: "upload.account") } }
    @Published private(set) var folder: Folder? { didSet { d.set(try? JSONEncoder().encode(folder), forKey: "upload.folder") } }
    @Published private(set) var signingIn = false
    @Published private(set) var waiting = 0
    /// Something the person needs to know or fix, in words for the screen.
    @Published private(set) var problem: String? { didSet { d.set(problem, forKey: "upload.problem") } }

    /// iOS hands this over when it wakes the app because background uploads finished.
    var wokenDone: (() -> Void)?

    let dropbox: Dropbox
    private let d: UserDefaults
    private let queue: UploadQueue
    private var session: URLSession!
    private var answers: [Int: Data] = [:]
    /// How many times in a row a photo has failed, to wait longer each time.
    private var tries: [String: Int] = [:]
    /// Photos Dropbox refused; tried again the next time the app is opened, not in a loop.
    private var held: Set<String> = []
    private var pumping = false, pumpAgain = false
    private var signIn: ASWebAuthenticationSession?

    private init(demo: Bool) {
        let config: URLSessionConfiguration
        if demo {
            d = UserDefaults(suiteName: "demo-upload")!; d.removePersistentDomain(forName: "demo-upload")
            queue = UploadQueue(dir: FileManager.default.temporaryDirectory.appendingPathComponent("demo-upload")); queue.clear()
            config = .ephemeral; config.protocolClasses = [DemoDropbox.self]
            dropbox = Dropbox(appKey: "demo", store: MemoryStore(["refresh": "demo"]), session: URLSession(configuration: config))
        } else {
            d = .standard; queue = .standard
            dropbox = Dropbox(appKey: Self.appKey, store: Keychain())
            config = .background(withIdentifier: "com.quantisheet.quanticam.uploads")
            config.sessionSendsLaunchEvents = true; config.isDiscretionary = false
        }
        config.httpMaximumConnectionsPerHost = 1
        offered = demo || !Self.appKey.isEmpty
        super.init()
        on = d.bool(forKey: "upload.on"); wifiOnly = d.bool(forKey: "upload.wifiOnly"); account = d.string(forKey: "upload.account")
        folder = d.data(forKey: "upload.folder").flatMap { try? JSONDecoder().decode(Folder.self, from: $0) }
        problem = d.string(forKey: "upload.problem"); waiting = queue.all().count
        if demo { account = "jobs@example.com"; folder = Folder(name: "QuantiCam", path: "/QuantiCam"); on = true }
        guard offered else { return }
        session = URLSession(configuration: config, delegate: self, delegateQueue: .main)
    }

    // MARK: Settings

    func turn(_ v: Bool) { on = v; if v { opened() } else { stopSending() } }
    func setWifiOnly(_ v: Bool) { wifiOnly = v; stopSending { self.pump() } }
    func choose(_ f: Folder) { folder = f }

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
            // Photos left over from another account must not land in this one.
            if let old = account, old != a.label { stopSending(); queue.clear(); folder = nil }
            account = a.label
            if folder == nil { folder = a.home }
            problem = nil; turn(true)
        } catch {
            if case UploadProblem.tryLater = error { problem = "Couldn't reach Dropbox. Check the connection and sign in again." }
            else { problem = "Dropbox sign-in didn't finish. Try again." }
        }
    }

    /// Signs out and forgets what was waiting. The photos themselves stay in the Photos library.
    func signOut() {
        turn(false); queue.clear()
        account = nil; folder = nil; wifiOnly = false; problem = nil; waiting = 0; tries = [:]; held = []
        Task { await dropbox.signOut() }
    }

    // MARK: Sending

    /// Called with each finished photo. It is lined up even if Photos refused it, so it still exists somewhere.
    nonisolated static func photoTaken(_ jpeg: Data, at: Date) { Task { @MainActor in await shared.lineUp(jpeg, at: at) } }

    private func lineUp(_ jpeg: Data, at: Date) async {
        guard on, account != nil, let folder else { return }
        let w = Waiting(name: "QuantiCam \(CameraModel.name.string(from: at)).jpg", takenAt: at, folder: folder.path), q = queue
        let task = UIApplication.shared.beginBackgroundTask(withName: "Line up a photo for upload")
        let ok = await Task.detached { (try? q.add(w, jpeg: jpeg)) != nil }.value
        if ok { waiting = queue.all().count; pump() } else { problem = "A photo couldn't be lined up for upload. It's in your Photos library." }
        UIApplication.shared.endBackgroundTask(task)
    }

    /// The app came to the front (or was woken): give everything another try right away.
    func opened() { guard offered else { return }; held = []; tries = [:]; pump() }

    private func stopSending(then: (() -> Void)? = nil) {
        guard session != nil else { return }
        session.getAllTasks { t in t.forEach { $0.cancel() }; DispatchQueue.main.async { then?() } }
    }

    /// Hands every waiting photo that isn't already on its way to iOS.
    private func pump() {
        guard offered, on, account != nil else { return }
        if pumping { pumpAgain = true; return }
        pumping = true
        let bg = UIApplication.shared.beginBackgroundTask(withName: "Start uploads")
        Task {
            repeat {
                pumpAgain = false
                let going = Set(await session.allTasks.filter { $0.state == .running || $0.state == .suspended }.compactMap(\.taskDescription))
                for w in queue.all() where !going.contains(w.id) && !held.contains(w.id) {
                    guard FileManager.default.fileExists(atPath: queue.photo(w).path) else { queue.remove(w); continue }
                    do {
                        var r = try await dropbox.uploadRequest(folder: w.folder, name: w.name, takenAt: w.takenAt)
                        guard on else { break }
                        r.allowsCellularAccess = !wifiOnly
                        let t = session.uploadTask(with: r, fromFile: queue.photo(w))
                        t.taskDescription = w.id
                        if let n = tries[w.id], n > 1 { t.earliestBeginDate = Date().addingTimeInterval(min(30 * pow(2, Double(n - 2)), 3600)) }
                        t.resume()
                    } catch {
                        if (error as? UploadProblem) == .signInAgain { problem = UploadProblem.signInWords }
                        break
                    }
                }
                waiting = queue.all().count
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
            queue.remove(w); tries[id] = nil
            waiting = queue.all().count
            if held.isEmpty { problem = nil }
            return
        }
        tries[id, default: 0] += 1
        guard error == nil else { pump(); return }
        switch UploadProblem.from(status: status, body: body) {
        case .refused(let words) where status != 422: held.insert(id); problem = words
        case .tryLater: pump()
        default:
            // The access token ran out while the photo waited, or (422) the person's team changed: renew and send again.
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

/// A pretend Dropbox inside the app for the simulator tour (`-demo-upload`), so its screens can be seen without an account.
final class DemoDropbox: URLProtocol {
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
        switch request.url!.path {
        case "/oauth2/token": answer = ["access_token": "demo", "expires_in": 14400]
        case "/2/files/list_folder": answer = ["has_more": false, "entries": (path.isEmpty ? ["Jobs", "Office", "QuantiCam", "Scans"] : []).map { [".tag": "folder", "name": $0, "path_display": "/" + $0] }]
        case "/2/files/create_folder_v2": answer = ["metadata": ["name": (path as NSString).lastPathComponent, "path_display": path]]
        default: answer = [:]
        }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: try! JSONSerialization.data(withJSONObject: answer))
        client?.urlProtocolDidFinishLoading(self)
    }
}
