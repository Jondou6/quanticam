import AVFoundation
import SwiftUI

struct CameraView: View {
    @StateObject private var cam = CameraModel()
    @ObservedObject private var prefs = Prefs.shared
    @ObservedObject private var whereNow = Where.shared
    @State private var settings = false
    @State private var blink = 0.0
    @State private var pinchStart: CGFloat = 1
    @Environment(\.scenePhase) private var phase

    private var video: Bool { prefs.mode == .video }
    /// Icons turn upright, the short way round (capture angle 90 is portrait).
    private var turn: Double {
        var t = 90 - Double(cam.captureAngle)
        if t > 180 { t -= 360 }; if t < -180 { t += 360 }
        return t
    }

    var body: some View {
        VStack(spacing: 0) {
            topBar
            // Where photos go and whether they got there. Videos aren't uploaded, so it isn't shown for them.
            if !video { UploadLine { settings = true } }
            viewfinder
            bottom
        }
        .background(Color.black.ignoresSafeArea())
        .animation(.easeInOut(duration: 0.28), value: turn)
        .sheet(isPresented: $settings, onDismiss: { cam.configure() }) { SettingsView().presentationDetents([.large]).presentationCornerRadius(26) }
        .onAppear { cam.start(); whereNow.follow(prefs.stamp.on && prefs.stamp.location) }
        .onChange(of: phase) { _, p in
            if p == .background { if cam.recording { cam.stopVideo(cutOff: true) }; cam.stop() }
            if p == .active && cam.available { cam.configure() }
            if p == .active { AutoUpload.shared.opened() }
            whereNow.follow(p == .active && prefs.stamp.on && prefs.stamp.location)
        }
    }

    private var topBar: some View {
        HStack {
            Round(symbol: flashSymbol, label: video ? "Light" : "Flash", turn: turn, tint: prefs.flash == .on ? P.amber : P.ink) {
                if video { prefs.flash = prefs.flash == .on ? .off : .on } else { prefs.flash = Flash.allCases[(Flash.allCases.firstIndex(of: prefs.flash)! + 1) % 3] }
                cam.applyTorch()
            }
            .accessibilityIdentifier("flash")
            Spacer()
            if cam.recording { RecTime(seconds: cam.recordedSeconds) } else { stampChip }
            Spacer()
            Round(symbol: "gearshape", label: "Settings", turn: turn) { settings = true }
                .accessibilityIdentifier("settings").disabled(cam.recording).opacity(cam.recording ? 0.35 : 1)
        }
        .padding(.horizontal, 16).frame(height: 60)
    }

    private var flashSymbol: String { switch prefs.flash { case .off: "bolt.slash"; case .auto: "bolt.badge.automatic"; case .on: "bolt.fill" } }

    private var stampChip: some View {
        let on = prefs.stamp.on
        return Button { prefs.stamp.on.toggle() } label: {
            HStack(spacing: 7) {
                Image(systemName: "clock").font(.system(size: 13, weight: .medium))
                Text(on ? "Stamp on" : "Stamp off").font(.system(size: 13, weight: .semibold))
            }
            .foregroundStyle(on ? P.amber : P.soft)
            .padding(.horizontal, 14).padding(.vertical, 8)
            .background(Capsule().fill(on ? P.amber.opacity(0.16) : P.glass))
            .overlay(Capsule().strokeBorder(on ? P.amber.opacity(0.4) : P.hairline, lineWidth: 0.75))
        }
        .buttonStyle(Sink())
        .accessibilityIdentifier("stamp-chip")
        .accessibilityLabel(on ? "Date stamp on" : "Date stamp off")
    }

    /// 3:4 for photos, 9:16 for videos: exactly the shape that is saved.
    private var viewfinder: some View {
        GeometryReader { geo in
            let ratio: CGFloat = video ? 9.0 / 16.0 : 3.0 / 4.0
            let w = min(geo.size.width, geo.size.height * ratio), h = w / ratio
            ZStack {
                if cam.available { PreviewLayerView(layer: cam.previewLayer) } else { DuskView() }
                stampPreview(size: CGSize(width: w, height: h))
                if prefs.grid { GridLines() }
                Color.black.opacity(blink).allowsHitTesting(false)
                if cam.zoom > 1.01 {
                    VStack { Spacer(); Text(String(format: "%.1f×", cam.zoom)).font(.system(size: 11, weight: .semibold)).foregroundStyle(P.amber).padding(.horizontal, 10).padding(.vertical, 6).background(Capsule().fill(P.glass)).padding(.bottom, 14) }
                }
            }
            .frame(width: w, height: h)
            .clipShape(RoundedRectangle(cornerRadius: video ? 0 : 14, style: .continuous))
            .contentShape(Rectangle())
            .gesture(MagnificationGesture().onChanged { v in cam.zoom(by: v / pinchStart); pinchStart = v }.onEnded { _ in pinchStart = 1 })
            .simultaneousGesture(SpatialTapGesture().onEnded { e in cam.focus(at: e.location) })
            .position(x: geo.size.width / 2, y: geo.size.height / 2)
            .overlay(alignment: .top) { problem }
        }
    }

    /// The live preview isn't stamped by the camera, so the stamp is drawn over it, turned to how the phone is held.
    @ViewBuilder private func stampPreview(size: CGSize) -> some View {
        let sideways = abs(turn) == 90
        StampOverlay(stamp: prefs.stamp, place: whereNow.place)
            .frame(width: sideways ? size.height : size.width, height: sideways ? size.width : size.height)
            .rotationEffect(.degrees(turn))
            .frame(width: size.width, height: size.height)
    }

    @ViewBuilder private var problem: some View {
        if let p = cam.problem {
            Text(p).font(.system(size: 13)).foregroundStyle(P.ink).padding(.horizontal, 16).padding(.vertical, 10)
                .background(Capsule().fill(Color(white: 0.13).opacity(0.9))).overlay(Capsule().strokeBorder(P.hairline, lineWidth: 0.75))
                .padding(.top, 12).transition(.opacity)
                .task(id: p) { try? await Task.sleep(nanoseconds: 3_500_000_000); cam.problem = nil }
        }
    }

    private var bottom: some View {
        VStack(spacing: 18) {
            HStack(spacing: 6) {
                ModeTab(title: "Photo", on: !video) { if video { prefs.mode = .photo; cam.configure() } }.accessibilityIdentifier("mode-photo")
                ModeTab(title: "Video", on: video) { if !video { prefs.mode = .video; cam.configure() } }.accessibilityIdentifier("mode-video")
            }
            .disabled(cam.recording)
            HStack {
                Thumb(image: cam.lastThumb, isVideo: cam.lastIsVideo, turn: turn)
                    .overlay(alignment: .topTrailing) { UploadBadge() }
                    .frame(maxWidth: .infinity, alignment: .leading)
                Shutter(video: video, recording: cam.recording, busy: cam.busy) {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    if !video {
                        cam.takePhoto()
                        blink = 0.85; withAnimation(.easeOut(duration: 0.26)) { blink = 0 }
                    } else if cam.recording { cam.stopVideo() } else { cam.startVideo() }
                }
                Round(symbol: "arrow.triangle.2.circlepath.camera", label: "Switch camera", turn: turn, size: 52) { prefs.front.toggle(); cam.configure() }
                    .accessibilityIdentifier("flip").disabled(cam.recording).opacity(cam.recording ? 0.35 : 1)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .padding(.horizontal, 32)
        }
        .padding(.top, 14).padding(.bottom, 18)
    }
}

private struct ModeTab: View {
    let title: String
    let on: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Text(title.uppercased()).font(.system(size: 11, weight: .semibold)).kerning(1.5).foregroundStyle(on ? P.ink : P.soft)
                Circle().fill(on ? P.red : .clear).frame(width: 4, height: 4)
            }
            .padding(.horizontal, 14).padding(.vertical, 6).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// White ring; a white disc for photos, a red disc for video that becomes a rounded square while recording.
private struct Shutter: View {
    let video: Bool, recording: Bool, busy: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            ZStack {
                Circle().strokeBorder(.white, lineWidth: 4).frame(width: 80, height: 80)
                RoundedRectangle(cornerRadius: recording ? 7 : 31, style: .continuous)
                    .fill(video ? P.red : .white).opacity(busy ? 0.6 : 1)
                    .frame(width: recording ? 28 : 62, height: recording ? 28 : 62)
                    .animation(.spring(response: 0.3, dampingFraction: 0.75), value: recording)
            }
        }
        .buttonStyle(Sink())
        .disabled(busy)
        .accessibilityIdentifier("shutter")
        .accessibilityLabel(!video ? "Take photo" : (recording ? "Stop recording" : "Record video"))
    }
}

private struct RecTime: View {
    let seconds: Int
    @State private var dim = false
    var body: some View {
        HStack(spacing: 7) {
            Circle().fill(.white.opacity(dim ? 0.25 : 1)).frame(width: 7, height: 7)
            Text(String(format: "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)).font(.system(size: 15, weight: .semibold).monospacedDigit()).foregroundStyle(.white)
        }
        .padding(.horizontal, 10).padding(.vertical, 5)
        .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(P.red))
        .onAppear { withAnimation(.easeInOut(duration: 0.7).repeatForever()) { dim = true } }
        .accessibilityIdentifier("rec-time")
    }
}

private struct Thumb: View {
    let image: UIImage?, isVideo: Bool, turn: Double
    var body: some View {
        Button { if let u = URL(string: "photos-redirect://") { UIApplication.shared.open(u) } } label: {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous).fill(P.raised)
                if let image { Image(uiImage: image).resizable().scaledToFill() }
                if isVideo && image != nil { Image(systemName: "play.fill").font(.system(size: 16)).foregroundStyle(.white) }
            }
            .frame(width: 52, height: 52)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(.white.opacity(0.7), lineWidth: 1))
            .rotationEffect(.degrees(turn))
        }
        .buttonStyle(Sink())
        .disabled(image == nil)
        .accessibilityIdentifier("thumb")
        .accessibilityLabel("Last photo or video")
    }
}

private struct GridLines: View {
    var body: some View {
        Canvas { c, size in
            var p = Path()
            for i in 1...2 {
                p.move(to: CGPoint(x: size.width * CGFloat(i) / 3, y: 0)); p.addLine(to: CGPoint(x: size.width * CGFloat(i) / 3, y: size.height))
                p.move(to: CGPoint(x: 0, y: size.height * CGFloat(i) / 3)); p.addLine(to: CGPoint(x: size.width, y: size.height * CGFloat(i) / 3))
            }
            c.stroke(p, with: .color(.white.opacity(0.32)), lineWidth: 0.75)
        }
        .allowsHitTesting(false)
    }
}

/// Hosts the camera's preview layer.
struct PreviewLayerView: UIViewRepresentable {
    let layer: AVCaptureVideoPreviewLayer
    func makeUIView(context: Context) -> Host { let v = Host(); v.preview = layer; v.layer.addSublayer(layer); return v }
    func updateUIView(_ v: Host, context: Context) {}
    final class Host: UIView {
        var preview: AVCaptureVideoPreviewLayer?
        override func layoutSubviews() { super.layoutSubviews(); preview?.frame = bounds }
    }
}
