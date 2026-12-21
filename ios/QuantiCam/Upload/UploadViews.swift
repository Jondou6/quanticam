import SwiftUI

/// The Auto-upload part of Settings. Signed out it is one row; signed in it shows the folder, Wi-Fi and what is waiting.
struct UploadSection: View {
    @ObservedObject private var u = AutoUpload.shared
    @State private var picking = false

    var body: some View {
        VStack(spacing: 0) {
            SectionLabel(text: "Auto-upload")
            Card {
                if let who = u.account {
                    ToggleRow(title: "Upload every photo", on: Binding(get: { u.on }, set: { u.turn($0) }), words: "To Dropbox, in the background", symbol: "icloud.and.arrow.up").accessibilityIdentifier("upload-on")
                    Hairline(inset: 50)
                    LinkRow(title: "Folder", words: folderWords, symbol: "folder") { picking = true }
                        .disabled(!u.on).opacity(u.on ? 1 : 0.4).accessibilityIdentifier("upload-folder")
                    Hairline(inset: 50)
                    ToggleRow(title: "Wi-Fi only", on: Binding(get: { u.wifiOnly }, set: { u.setWifiOnly($0) }), words: u.wifiOnly ? "Photos wait until you're on Wi-Fi" : "Uses mobile data too", symbol: "wifi", enabled: u.on)
                    Hairline(inset: 50)
                    HStack {
                        Text(who).font(.system(size: 13)).foregroundStyle(P.soft).lineLimit(1).truncationMode(.middle)
                        Spacer()
                        Button("Sign out") { u.signOut() }.font(.system(size: 15)).foregroundStyle(P.ink).buttonStyle(.plain).accessibilityIdentifier("upload-sign-out")
                    }
                    .padding(.leading, 50).padding(.trailing, 16).padding(.vertical, 13)
                } else {
                    LinkRow(title: u.signingIn ? "Signing in to Dropbox…" : "Sign in to Dropbox", words: "Every photo you take also goes to a folder you pick", symbol: "icloud.and.arrow.up") { u.startSignIn() }
                        .disabled(u.signingIn).accessibilityIdentifier("upload-sign-in")
                }
            }
            status
        }
        .sheet(isPresented: $picking) { FolderPicker().presentationDetents([.large]).presentationCornerRadius(26) }
    }

    private var folderWords: String {
        guard let f = u.folder else { return "Choose a folder" }
        return f.path.isEmpty ? "All of Dropbox" : f.path
    }

    @ViewBuilder private var status: some View {
        let words = u.problem ?? (u.account == nil ? nil : u.waiting == 1 ? "1 photo waiting to upload" : u.waiting > 1 ? "\(u.waiting) photos waiting to upload" : u.on ? "Everything is uploaded" : nil)
        if let words {
            Text(words).font(.system(size: 13)).foregroundStyle(u.problem == nil ? P.soft : P.amber)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6).padding(.top, 8)
                .contentShape(Rectangle())
                .onTapGesture { if u.problem == UploadProblem.signInWords { u.startSignIn() } }
                .accessibilityIdentifier("upload-status")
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

/// Walks through the Dropbox folders to pick one, or make a new one.
struct FolderPicker: View {
    @Environment(\.dismiss) private var dismiss
    @State private var trail = [Folder(name: "Dropbox", path: "")]
    @State private var list: [Folder]?
    @State private var problem: String?
    @State private var tries = 0
    @State private var naming = false
    @State private var newName = ""
    @FocusState private var typing: Bool

    private var here: Folder { trail.last! }
    private var cleanName: String { newName.replacingOccurrences(of: "/", with: "").trimmingCharacters(in: .whitespaces) }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                round("chevron.left", "Back") { if naming { naming = false } else if trail.count > 1 { trail.removeLast() } else { dismiss() } }.accessibilityIdentifier("folder-back")
                Text(here.name).font(.system(size: 17, weight: .semibold)).foregroundStyle(P.ink).lineLimit(1).frame(maxWidth: .infinity)
                round("plus", "New folder") { newName = ""; naming = true; typing = true }.disabled(list == nil).accessibilityIdentifier("folder-new")
            }
            .padding(.horizontal, 18).padding(.top, 18).padding(.bottom, 12)
            Hairline(inset: 0)
            if naming { nameField }
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
            Hairline(inset: 0)
            Button { AutoUpload.shared.choose(here); dismiss() } label: {
                Text("Upload to \(here.name)").font(.system(size: 17, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                    .frame(maxWidth: .infinity).padding(.vertical, 15).padding(.horizontal, 16)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(LinearGradient(colors: [P.redTop, P.redBottom], startPoint: .top, endPoint: .bottom)))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(.white.opacity(0.2), lineWidth: 0.75))
            }
            .buttonStyle(Sink()).disabled(list == nil).opacity(list == nil ? 0.4 : 1)
            .padding(.horizontal, 18).padding(.vertical, 14)
            .accessibilityIdentifier("folder-use")
        }
        .background(P.card.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .task(id: "\(here.path)|\(tries)") {
            list = nil; problem = nil
            do { list = try await AutoUpload.shared.dropbox.folders(in: here.path) }
            catch { if !Task.isCancelled { problem = (error as? UploadProblem)?.words ?? "Dropbox didn't answer." } }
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
            do { trail.append(try await AutoUpload.shared.dropbox.createFolder(in: parent, name: name)) }
            catch { problem = (error as? UploadProblem)?.words }
            naming = false
        }
    }

    private func round(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold)).foregroundStyle(P.ink).frame(width: 36, height: 36).background(Circle().fill(P.fill))
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }
}

/// A small mark on the last-photo picture while photos are waiting, amber when something needs fixing.
struct UploadBadge: View {
    @ObservedObject private var u = AutoUpload.shared
    var body: some View {
        if u.on && (u.waiting > 0 || u.problem != nil) {
            Image(systemName: "icloud.and.arrow.up").font(.system(size: 10, weight: .semibold)).foregroundStyle(u.problem == nil ? P.ink : P.amber)
                .frame(width: 22, height: 22).background(Circle().fill(P.raised)).overlay(Circle().strokeBorder(P.hairline, lineWidth: 0.75))
                .offset(x: 7, y: -7).allowsHitTesting(false)
                .accessibilityIdentifier("upload-badge").accessibilityLabel(u.problem == nil ? "Uploading" : "Upload needs attention")
        }
    }
}
