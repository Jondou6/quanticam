import SwiftUI

/// The Auto-upload part of Settings. Signed out it is where to connect; signed in it shows the folder, Wi-Fi and what is waiting.
struct UploadSection: View {
    @ObservedObject private var u = AutoUpload.shared
    @ObservedObject private var prefs = Prefs.shared
    @State private var choosing = false
    @State private var picking = false
    @State private var connecting = false

    var body: some View {
        VStack(spacing: 0) {
            SectionLabel(text: "Auto-upload")
            Card {
                if let who = u.account {
                    ToggleRow(title: "Upload every photo", on: Binding(get: { u.on }, set: { u.turn($0) }), words: "To \(u.cloud.label), in the background", symbol: "icloud.and.arrow.up").accessibilityIdentifier("upload-on")
                    Hairline(inset: 50)
                    LinkRow(title: "Folder", words: u.place ?? "Choose a folder", symbol: "folder") { picking = true }
                        .accessibilityIdentifier("upload-folder")
                    Hairline(inset: 50)
                    if u.cloud == .dropbox {
                        ToggleRow(title: "Folder for each note", on: $u.byNote, words: "Named after the note, such as a job or site", symbol: "text.alignleft").accessibilityIdentifier("upload-by-note")
                        Hairline(inset: 50)
                    }
                    LinkRow(title: "Upload photos", words: "Pick ones you took earlier", symbol: "photo.on.rectangle") { choosing = true }
                        .accessibilityIdentifier("upload-photos")
                    Hairline(inset: 50)
                    ToggleRow(title: "Wi-Fi only", on: Binding(get: { u.wifiOnly }, set: { u.setWifiOnly($0) }), words: u.wifiOnly ? "Photos wait until you're on Wi-Fi" : "Uses mobile data too", symbol: "wifi")
                    Hairline(inset: 50)
                    HStack {
                        Text(who).font(.system(size: 13)).foregroundStyle(P.soft).lineLimit(1).truncationMode(.middle)
                        Spacer()
                        Button("Sign out") { u.signOut() }.font(.system(size: 15)).foregroundStyle(P.ink).buttonStyle(.plain).accessibilityIdentifier("upload-sign-out")
                    }
                    .padding(.leading, 50).padding(.trailing, 16).padding(.vertical, 13)
                } else {
                    if u.dropboxOffered {
                        LinkRow(title: "Dropbox", words: u.signingIn ? "Signing in…" : "Sign in and pick a folder", symbol: "icloud.and.arrow.up") { u.startSignIn() }
                            .disabled(u.signingIn).accessibilityIdentifier("upload-sign-in")
                        Hairline(inset: 50)
                    }
                    LinkRow(title: "QuantiLink", words: "Connect with an access key", symbol: "link") { connecting = true }
                        .disabled(u.signingIn).accessibilityIdentifier("upload-quantilink")
                }
            }
            status
        }
        .sheet(isPresented: $choosing) { PhotoPicker { u.send($0) }.ignoresSafeArea() }
        .alert(u.missed == 1 ? "1 photo couldn't be uploaded" : "\(u.missed) photos couldn't be uploaded", isPresented: Binding(get: { u.missed > 0 }, set: { if !$0 { u.missed = 0 } })) {
            Button("OK") {}
        } message: { Text("Photos didn't hand them over. If they're in iCloud, check your connection and pick them again.") }
        .sheet(isPresented: $picking) { FolderPicker(cloud: u.cloud).presentationDetents([.large]).presentationCornerRadius(26) }
        .sheet(isPresented: $connecting) { QuantiLinkConnect().presentationDetents([.large]).presentationCornerRadius(26) }
    }

    @ViewBuilder private var status: some View {
        let words = u.account == nil ? u.problem ?? "Every photo you take also goes to a folder you pick, in the background." : u.on || u.waiting > 0 || u.problem != nil ? u.status.words : nil
        if let words {
            HStack(spacing: 4) {
                Text(words).font(.system(size: 13)).foregroundStyle(u.problem == nil ? P.soft : P.amber)
                    .frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("upload-status")
                if u.signInNeeded {
                    TextAction(words: u.cloud == .quantiLink ? "Connect" : "Sign in") { if u.cloud == .quantiLink { connecting = true } else { u.startSignIn() } }
                } else if u.canRetry {
                    TextAction(words: "Try again") { u.retry() }
                }
            }
            .padding(.leading, 6).padding(.top, 8)
        }
    }
}

private struct TextAction: View {
    let words: String
    let action: () -> Void
    var body: some View {
        Button(words, action: action).font(.system(size: 13, weight: .semibold)).foregroundStyle(P.ink).buttonStyle(.plain)
            .padding(.horizontal, 10).padding(.vertical, 8).contentShape(Rectangle()).fixedSize()
    }
}

/// One line on the camera: how uploads are going, and where the photos go. Pressing it opens Settings. When the photo just
/// taken isn't going by itself, it offers to send it and shows where to.
struct UploadLine: View {
    let settings: () -> Void
    @ObservedObject private var u = AutoUpload.shared
    @ObservedObject private var prefs = Prefs.shared

    var body: some View {
        if u.showing {
            let s = u.status, trouble = s.kind == .trouble, offer = u.offersLast
            HStack(spacing: 7) {
                Button(action: settings) {
                    HStack(spacing: 7) {
                        Image(systemName: s.kind == .done && !offer ? "checkmark" : "icloud.and.arrow.up").font(.system(size: 12, weight: .semibold)).foregroundStyle(trouble ? P.amber : P.ink)
                        if !offer {
                            Text(s.words).font(.system(size: 13, weight: .semibold)).foregroundStyle(trouble ? P.amber : P.ink)
                                .lineLimit(trouble ? 2 : 1).multilineTextAlignment(.leading).layoutPriority(1).accessibilityIdentifier("upload-line-status")
                            Spacer(minLength: 8)
                        }
                        if !trouble && !u.canRetry {
                            Text(u.place ?? "").font(.system(size: 13)).foregroundStyle(P.soft).lineLimit(1).truncationMode(.middle).accessibilityIdentifier("upload-line-where")
                        }
                        if offer { Spacer(minLength: 0) }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain).accessibilityIdentifier("upload-line")
                if offer { TextAction(words: "Upload last photo") { u.sendLast() }.accessibilityIdentifier("upload-line-last") }
                else if u.signInNeeded { TextAction(words: "Fix", action: settings) } else if u.canRetry { TextAction(words: "Try again") { u.retry() } }
            }
            .padding(.horizontal, 6).frame(minHeight: 34).frame(maxWidth: 460).padding(.horizontal, 16).padding(.bottom, 4)
        }
    }
}

/// A row that leads somewhere, with a chevron.
private struct LinkRow: View {
    let title: String, words: String, symbol: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).font(.system(size: 16)).foregroundStyle(P.soft).frame(width: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 17)).foregroundStyle(P.ink)
                    Text(words).font(.system(size: 13)).foregroundStyle(P.soft).lineLimit(2).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 8)
                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(P.faint)
            }
            .padding(.horizontal, 16).padding(.vertical, 11).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// Walks through the service's folders to pick one, or make a new one.
struct FolderPicker: View {
    let cloud: Cloud
    @Environment(\.dismiss) private var dismiss
    @State private var trail: [Folder]
    @State private var list: [Folder]?
    @State private var problem: String?
    @State private var tries = 0
    @State private var naming = false
    @State private var newName = ""
    @FocusState private var typing: Bool

    init(cloud: Cloud) { self.cloud = cloud; _trail = State(initialValue: [Folder(name: cloud.label, path: "")]) }

    private var here: Folder { trail.last! }
    /// QuantiLink's top level only lists its shared folders; files go inside one of them.
    private var inside: Bool { cloud != .quantiLink || trail.count > 1 }
    private var ready: Bool { list != nil && inside }
    /// QuantiLink's paths are ids, so the folder is written out as the names walked through.
    private var picked: Folder { cloud == .quantiLink ? Folder(name: here.name, path: here.path, shown: trail.dropFirst().map(\.name).joined(separator: " / ")) : here }
    private var cleanName: String { newName.replacingOccurrences(of: "/", with: "").trimmingCharacters(in: .whitespaces) }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                round("chevron.left", "Back") { if naming { naming = false } else if trail.count > 1 { trail.removeLast() } else { dismiss() } }.accessibilityIdentifier("folder-back")
                Text(here.name).font(.system(size: 17, weight: .semibold)).foregroundStyle(P.ink).lineLimit(1).frame(maxWidth: .infinity)
                round("plus", "New folder") { newName = ""; naming = true; typing = true }.disabled(!ready).opacity(inside ? 1 : 0).accessibilityIdentifier("folder-new")
            }
            .padding(.horizontal, 18).padding(.top, 18).padding(.bottom, 12)
            Hairline(inset: 0)
            if naming { nameField }
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
            Hairline(inset: 0)
            Button { AutoUpload.shared.choose(picked); dismiss() } label: {
                Text(inside ? "Upload to \(here.name)" : "Pick a folder").font(.system(size: 17, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                    .frame(maxWidth: .infinity).padding(.vertical, 15).padding(.horizontal, 16)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(LinearGradient(colors: [P.redTop, P.redBottom], startPoint: .top, endPoint: .bottom)))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(.white.opacity(0.2), lineWidth: 0.75))
            }
            .buttonStyle(Sink()).disabled(!ready).opacity(ready ? 1 : 0.4)
            .padding(.horizontal, 18).padding(.vertical, 14)
            .accessibilityIdentifier("folder-use")
        }
        .background(P.card.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .task(id: "\(here.path)|\(tries)") {
            list = nil; problem = nil
            do { list = try await AutoUpload.shared.service.folders(in: here.path) }
            catch { if !Task.isCancelled { problem = words(error) } }
        }
    }

    @ViewBuilder private var content: some View {
        if let problem {
            VStack(spacing: 14) {
                Text(problem).font(.system(size: 15)).foregroundStyle(P.soft).multilineTextAlignment(.center).padding(.horizontal, 40)
                Button("Try again") { tries += 1 }.font(.system(size: 17, weight: .semibold)).foregroundStyle(P.ink).buttonStyle(.plain)
            }
        } else if let list {
            if list.isEmpty { Text("No folders in here").font(.system(size: 15)).foregroundStyle(P.faint) } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(list, id: \.path) { f in
                            Button { naming = false; trail.append(f) } label: {
                                HStack(spacing: 14) {
                                    Image(systemName: "folder").font(.system(size: 16)).foregroundStyle(P.soft).frame(width: 22)
                                    Text(f.name).font(.system(size: 17)).foregroundStyle(P.ink).lineLimit(1)
                                    Spacer(minLength: 8)
                                    Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(P.faint)
                                }
                                .padding(.horizontal, 20).padding(.vertical, 14).contentShape(Rectangle())
                            }
                            .buttonStyle(.plain).accessibilityIdentifier("folder-\(f.name)")
                            Hairline(inset: 56)
                        }
                    }
                }
            }
        } else { ProgressView().tint(P.soft) }
    }

    private var nameField: some View {
        HStack {
            TextField("", text: $newName, prompt: Text("Folder name").foregroundStyle(P.faint))
                .font(.system(size: 17)).foregroundStyle(P.ink).tint(P.red).focused($typing).submitLabel(.done).onSubmit(make).accessibilityIdentifier("folder-name")
            Button("Create", action: make).font(.system(size: 17, weight: .semibold)).foregroundStyle(cleanName.isEmpty ? P.faint : P.ink)
                .buttonStyle(.plain).disabled(cleanName.isEmpty).accessibilityIdentifier("folder-create")
        }
        .padding(.horizontal, 16).padding(.vertical, 14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(P.raised))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
        .padding(.horizontal, 18).padding(.vertical, 12)
    }

    private func make() {
        let name = cleanName, parent = here.path
        guard !name.isEmpty else { return }
        Task {
            do { trail.append(try await AutoUpload.shared.service.createFolder(in: parent, name: name)) }
            catch { problem = words(error) }
            naming = false
        }
    }

    private func words(_ error: Error) -> String {
        switch error as? UploadProblem {
        case .refused(let s), .tryLater(let s): s
        case .signInAgain: cloud.signInWords
        case nil: "\(cloud.label) didn't answer."
        }
    }

    private func round(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold)).foregroundStyle(P.ink).frame(width: 36, height: 36).background(Circle().fill(P.fill))
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }
}

/// Connects QuantiLink with an access key made there.
struct QuantiLinkConnect: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var u = AutoUpload.shared
    @State private var key = ""
    @State private var address = QuantiLink.home.replacingOccurrences(of: "https://", with: "")
    @State private var problem: String?
    private enum Box { case key, address }
    @FocusState private var typing: Box?

    private var ready: Bool { !u.signingIn && !key.trimmingCharacters(in: .whitespaces).isEmpty && !address.trimmingCharacters(in: .whitespaces).isEmpty }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left").font(.system(size: 15, weight: .semibold)).foregroundStyle(P.ink).frame(width: 36, height: 36).background(Circle().fill(P.fill))
                }
                .buttonStyle(.plain).accessibilityLabel("Back")
                Text("Connect QuantiLink").font(.system(size: 17, weight: .semibold)).foregroundStyle(P.ink).lineLimit(1).frame(maxWidth: .infinity)
                Color.clear.frame(width: 36, height: 36)
            }
            .padding(.horizontal, 18).padding(.top, 18).padding(.bottom, 12)
            Hairline(inset: 0)
            ScrollView {
                VStack(spacing: 0) {
                    SectionLabel(text: "Access key")
                    // One-time code keeps iOS from offering to save the key as a password.
                    box(.key, SecureField("", text: $key, prompt: Text("Paste your key").foregroundStyle(P.faint)).textContentType(.oneTimeCode).keyboardType(.asciiCapable).accessibilityIdentifier("quantilink-key"))
                    Text("In QuantiLink on the web, choose your name, Account settings, then Desktop sync. Create a key named QuantiCam and copy it. You can disconnect it there at any time.")
                        .font(.system(size: 13)).foregroundStyle(P.soft).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6).padding(.top, 8)
                    SectionLabel(text: "Address")
                    box(.address, TextField("", text: $address, prompt: Text("consensusportal.com").foregroundStyle(P.faint)).textContentType(.URL).keyboardType(.URL).accessibilityIdentifier("quantilink-address"))
                    if let problem {
                        Text(problem).font(.system(size: 13)).foregroundStyle(P.amber).frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 6).padding(.top, 14).accessibilityIdentifier("quantilink-problem")
                    }
                }
                .padding(.horizontal, 18)
            }
            .scrollDismissesKeyboard(.interactively)
            Hairline(inset: 0)
            Button(action: connect) {
                Text(u.signingIn ? "Connecting…" : "Connect").font(.system(size: 17, weight: .semibold)).foregroundStyle(.white)
                    .frame(maxWidth: .infinity).padding(.vertical, 15).padding(.horizontal, 16)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(LinearGradient(colors: [P.redTop, P.redBottom], startPoint: .top, endPoint: .bottom)))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(.white.opacity(0.2), lineWidth: 0.75))
            }
            .buttonStyle(Sink()).disabled(!ready).opacity(ready ? 1 : 0.4)
            .padding(.horizontal, 18).padding(.vertical, 14)
            .accessibilityIdentifier("quantilink-go")
        }
        .background(P.card.ignoresSafeArea())
        .preferredColorScheme(.dark)
    }

    private func box(_ which: Box, _ field: some View) -> some View {
        field.font(.system(size: 17)).foregroundStyle(P.ink).tint(P.red).focused($typing, equals: which).submitLabel(.go).onSubmit(connect)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
            .padding(.horizontal, 16).padding(.vertical, 14)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(P.raised))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
    }

    private func connect() {
        guard ready else { return }
        typing = nil; problem = nil
        Task { problem = await u.connectQuantiLink(address: address, key: key); if problem == nil { dismiss() } }
    }
}

/// A small mark on the last-photo picture while photos are waiting, amber when something needs fixing.
struct UploadBadge: View {
    @ObservedObject private var u = AutoUpload.shared
    var body: some View {
        if u.account != nil && (u.waiting > 0 || u.problem != nil) {
            Image(systemName: "icloud.and.arrow.up").font(.system(size: 10, weight: .semibold)).foregroundStyle(u.problem == nil ? P.ink : P.amber)
                .frame(width: 22, height: 22).background(Circle().fill(P.raised)).overlay(Circle().strokeBorder(P.hairline, lineWidth: 0.75))
                .offset(x: 7, y: -7).allowsHitTesting(false)
                .accessibilityIdentifier("upload-badge").accessibilityLabel(u.problem == nil ? "Uploading" : "Upload needs attention")
        }
    }
}
