import SwiftUI
import UIKit

/// QuantiClip's dark palette: a camera is dark in light and dark mode alike.
enum P {
    static let red = Color(red: 0xD6 / 255, green: 0x30 / 255, blue: 0x2A / 255)
    static let redTop = Color(red: 0xE8 / 255, green: 0x46 / 255, blue: 0x3E / 255)
    static let redBottom = Color(red: 0xB8 / 255, green: 0x1F / 255, blue: 0x1E / 255)
    static let card = Color(red: 0x16 / 255, green: 0x16 / 255, blue: 0x18 / 255)
    static let raised = Color(red: 0x22 / 255, green: 0x22 / 255, blue: 0x25 / 255)
    static let ink = Color(red: 0xF5 / 255, green: 0xF5 / 255, blue: 0xF7 / 255)
    static let soft = Color(red: 0x98 / 255, green: 0x98 / 255, blue: 0x9D / 255)
    static let faint = Color(red: 0x63 / 255, green: 0x63 / 255, blue: 0x66 / 255)
    static let hairline = Color.white.opacity(0.12)
    static let fill = Color.white.opacity(0.10)
    static let glass = Color.black.opacity(0.35)
    static let amber = Color(red: 1, green: 0xB1 / 255, blue: 0x3B / 255)
}

/// A round glass button over the camera. The icon turns with the phone.
struct Round: View {
    let symbol: String
    let label: String
    var turn: Double = 0
    var tint: Color = P.ink
    var size: CGFloat = 44
    let action: () -> Void

    var body: some View {
        Button(action: { UIImpactFeedbackGenerator(style: .light).impactOccurred(); action() }) {
            Image(systemName: symbol)
                .font(.system(size: size * 0.38, weight: .regular))
                .foregroundStyle(tint)
                .rotationEffect(.degrees(turn))
                .frame(width: size, height: size)
                .background(Circle().fill(P.glass))
                .overlay(Circle().strokeBorder(P.hairline, lineWidth: 0.75))
        }
        .buttonStyle(Sink())
        .accessibilityLabel(label)
    }
}

/// Presses sink a little, with a spring.
struct Sink: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.92 : 1).animation(.spring(response: 0.25, dampingFraction: 0.6), value: configuration.isPressed)
    }
}

/// A quiet dusk scene, drawn, so no photo ships in the app. Used behind the stamp preview and on the simulator.
enum Dusk {
    static func draw(in ctx: CGContext, size: CGSize) {
        let colors = [UIColor(red: 0.11, green: 0.16, blue: 0.27, alpha: 1), UIColor(red: 0.29, green: 0.30, blue: 0.43, alpha: 1), UIColor(red: 0.69, green: 0.46, blue: 0.42, alpha: 1)].map(\.cgColor)
        let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors as CFArray, locations: [0, 0.55, 1])!
        ctx.drawLinearGradient(g, start: .zero, end: CGPoint(x: 0, y: size.height), options: [])
        ctx.setFillColor(UIColor(red: 1, green: 0.85, blue: 0.66, alpha: 0.33).cgColor)
        let r = min(size.width, size.height) * 0.16
        ctx.fillEllipse(in: CGRect(x: size.width * 0.72 - r, y: size.height * 0.62 - r, width: r * 2, height: r * 2))
        let p = CGMutablePath()
        p.move(to: CGPoint(x: 0, y: size.height * 0.72))
        p.addCurve(to: CGPoint(x: size.width * 0.7, y: size.height * 0.7), control1: CGPoint(x: size.width * 0.25, y: size.height * 0.6), control2: CGPoint(x: size.width * 0.45, y: size.height * 0.8))
        p.addCurve(to: CGPoint(x: size.width, y: size.height * 0.68), control1: CGPoint(x: size.width * 0.85, y: size.height * 0.64), control2: CGPoint(x: size.width * 0.95, y: size.height * 0.7))
        p.addLine(to: CGPoint(x: size.width, y: size.height)); p.addLine(to: CGPoint(x: 0, y: size.height)); p.closeSubpath()
        ctx.addPath(p); ctx.setFillColor(UIColor(red: 0.08, green: 0.09, blue: 0.12, alpha: 1).cgColor); ctx.fillPath()
    }
}

struct DuskView: View {
    var body: some View {
        Canvas { c, size in c.withCGContext { Dusk.draw(in: $0, size: size) } }
    }
}

/// The stamp exactly as it will be drawn, over whatever is behind it. Ticks each second.
struct StampOverlay: View {
    let stamp: Stamp
    var place: Place? = nil
    var scale: CGFloat = 1
    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { t in
            Canvas { c, size in
                c.withCGContext { StampPainter.draw(in: $0, size: size, lines: stamp.lines(at: t.date, place: place), stamp: stamp, scale: scale) }
            }
        }
        .allowsHitTesting(false)
    }
}

/// A grouped list, as in Settings, with QuantiClip's hairline edges.
struct Card<Content: View>: View {
    @ViewBuilder let content: Content
    var body: some View {
        VStack(spacing: 0) { content }
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(P.raised))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
    }
}

struct Hairline: View {
    var inset: CGFloat = 16
    var body: some View { Rectangle().fill(P.hairline).frame(height: 0.75).padding(.leading, inset) }
}

struct ToggleRow: View {
    let title: String
    @Binding var on: Bool
    var words: String? = nil
    var symbol: String? = nil
    var enabled = true
    var body: some View {
        Toggle(isOn: $on) {
            HStack(spacing: 12) {
                if let symbol { Image(systemName: symbol).font(.system(size: 16)).foregroundStyle(P.soft).frame(width: 22) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 17)).foregroundStyle(P.ink)
                    if let words { Text(words).font(.system(size: 13)).foregroundStyle(P.soft) }
                }
            }
        }
        .tint(P.red)
        .padding(.horizontal, 16).padding(.vertical, 11)
        .disabled(!enabled).opacity(enabled ? 1 : 0.4)
    }
}

struct SectionLabel: View {
    let text: String
    var body: some View {
        Text(text.uppercased()).font(.system(size: 11, weight: .semibold)).kerning(0.7).foregroundStyle(P.soft)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 6).padding(.top, 22).padding(.bottom, 8)
    }
}

/// Equal-width choices in a sunken track; the chosen one is raised.
struct Segmented<T: Hashable>: View {
    let options: [T]
    @Binding var chosen: T
    let label: (T) -> String
    var body: some View {
        HStack(spacing: 3) {
            ForEach(options, id: \.self) { o in
                let on = o == chosen
                Button { withAnimation(.easeOut(duration: 0.15)) { chosen = o } } label: {
                    Text(label(o)).font(.system(size: 13, weight: on ? .semibold : .regular)).foregroundStyle(on ? P.ink : P.soft)
                        .frame(maxWidth: .infinity, minHeight: 34)
                        .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(on ? Color(white: 0.23) : .clear))
                        .contentShape(Rectangle())
                }.buttonStyle(.plain)
            }
        }
        .padding(3)
        .background(RoundedRectangle(cornerRadius: 11, style: .continuous).fill(Color(white: 0.055)))
        .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).strokeBorder(P.hairline, lineWidth: 0.75))
    }
}
