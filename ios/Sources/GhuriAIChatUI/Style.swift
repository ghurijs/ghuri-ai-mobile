// Level 1 of docs/mobile-client.md, section 4: the screens take the app's tint and Dynamic Type, and follow light and
// dark; GhuriChatStyle overrides any of it.
//
//     GhuriChatView(controller: chat)
//         .ghuriChatStyle(GhuriChatStyle(accent: .indigo, cornerRadius: 12))
import SwiftUI
import UIKit

/// The chat's colours. Each one is dynamic (light and dark) unless the app gives a fixed one.
public struct GhuriChatColors {
    public var background: Color
    public var text: Color
    /// Secondary text: subtitles, the footer, counts.
    public var muted: Color
    public var separator: Color
    public var userBubble: Color
    public var onUserBubble: Color
    /// The composer's field and the photo tray.
    public var composer: Color
    /// Cards inside the conversation (confirm, full) and the starters.
    public var card: Color
    /// A tool step's chip.
    public var step: Color
    public var photoPlaceholder: Color
    /// A step that finished, an allowance.
    public var success: Color
    /// A step that failed, a photo that did not upload. Used for nothing else.
    public var danger: Color
    public var warningBackground: Color
    public var warningBorder: Color
    public var warningIcon: Color
    public var dangerBackground: Color
    public var dangerBorder: Color

    public init(
        background: Color = Color(uiColor: .systemBackground),
        text: Color = Color(uiColor: .label),
        muted: Color = Color(uiColor: .secondaryLabel),
        separator: Color = Color(uiColor: .separator),
        userBubble: Color = Color(uiColor: .secondarySystemBackground),
        onUserBubble: Color = Color(uiColor: .label),
        composer: Color = Color(uiColor: .secondarySystemBackground),
        card: Color = GhuriChatColors.dynamic(light: 0xFFFFFF, dark: 0x1C1C1E),
        step: Color = Color(uiColor: .secondarySystemBackground),
        photoPlaceholder: Color = Color(uiColor: .systemGray4),
        success: Color = Color(uiColor: .systemGreen),
        danger: Color = Color(uiColor: .systemRed),
        warningBackground: Color = GhuriChatColors.dynamic(light: 0xFFF8DC, dark: 0x3A3220),
        warningBorder: Color = GhuriChatColors.dynamic(light: 0xF2CF5B, dark: 0x7A6526),
        warningIcon: Color = GhuriChatColors.dynamic(light: 0x8A6A00, dark: 0xF2CF5B),
        dangerBackground: Color = GhuriChatColors.dynamic(light: 0xFDF2F3, dark: 0x2E1A1D),
        dangerBorder: Color = GhuriChatColors.dynamic(light: 0xF3C2C8, dark: 0x6B2A33)
    ) {
        self.background = background
        self.text = text
        self.muted = muted
        self.separator = separator
        self.userBubble = userBubble
        self.onUserBubble = onUserBubble
        self.composer = composer
        self.card = card
        self.step = step
        self.photoPlaceholder = photoPlaceholder
        self.success = success
        self.danger = danger
        self.warningBackground = warningBackground
        self.warningBorder = warningBorder
        self.warningIcon = warningIcon
        self.dangerBackground = dangerBackground
        self.dangerBorder = dangerBorder
    }

    /// A colour for light and dark, from two 0xRRGGBB values.
    public static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(rgb: dark) : UIColor(rgb: light) })
    }
}

extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255, green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255, alpha: 1
        )
    }
}

/// The chat's type. Every default is a Dynamic Type text style, so it follows the user's text size.
public struct GhuriChatFonts {
    public var body: Font
    public var bodyEmphasized: Font
    public var secondary: Font
    public var caption: Font
    public var footnote: Font
    public var cardTitle: Font
    public var emptyTitle: Font
    public var navigationTitle: Font
    public var navigationSubtitle: Font
    public var code: Font

    public init(
        body: Font = .body,
        bodyEmphasized: Font = .body.weight(.semibold),
        secondary: Font = .subheadline,
        caption: Font = .footnote,
        footnote: Font = .caption,
        cardTitle: Font = .headline,
        emptyTitle: Font = .largeTitle.weight(.bold),
        navigationTitle: Font = .headline,
        navigationSubtitle: Font = .caption,
        code: Font = .system(.footnote, design: .monospaced)
    ) {
        self.body = body
        self.bodyEmphasized = bodyEmphasized
        self.secondary = secondary
        self.caption = caption
        self.footnote = footnote
        self.cardTitle = cardTitle
        self.emptyTitle = emptyTitle
        self.navigationTitle = navigationTitle
        self.navigationSubtitle = navigationSubtitle
        self.code = code
    }
}

/// Everything about the chat's look. The defaults follow the app: its tint, Dynamic Type, light and dark.
public struct GhuriChatStyle {
    /// Buttons that act (Send, Confirm, Try again), links, the "Needs your OK" mark. Nil: the app's tint.
    public var accent: Color?
    /// The text on an accent button. Nil: black or white, whichever reads better on `accent` in the current light or
    /// dark mode (white when `accent` is nil, i.e. the app's tint: an app whose tint is light in dark mode passes
    /// `accent` or `onAccent`).
    public var onAccent: Color?
    public var colors: GhuriChatColors
    public var fonts: GhuriChatFonts
    /// Cards (confirm, problems, full).
    public var cornerRadius: CGFloat
    public var bubbleRadius: CGFloat
    public var stepRadius: CGFloat
    public var buttonRadius: CGFloat
    public var photoRadius: CGFloat

    public init(
        accent: Color? = nil, onAccent: Color? = nil, colors: GhuriChatColors = GhuriChatColors(),
        fonts: GhuriChatFonts = GhuriChatFonts(), cornerRadius: CGFloat = 16, bubbleRadius: CGFloat = 20,
        stepRadius: CGFloat = 10, buttonRadius: CGFloat = 12, photoRadius: CGFloat = 12
    ) {
        self.accent = accent
        self.onAccent = onAccent
        self.colors = colors
        self.fonts = fonts
        self.cornerRadius = cornerRadius
        self.bubbleRadius = bubbleRadius
        self.stepRadius = stepRadius
        self.buttonRadius = buttonRadius
        self.photoRadius = photoRadius
    }
}

extension GhuriChatStyle {
    /// The text colour on an accent fill in `scheme`.
    func onAccent(in scheme: ColorScheme) -> Color {
        if let onAccent { return onAccent }
        guard let accent else { return .white }
        return GhuriContrast.darkText(on: accent, in: scheme) ? .black : .white
    }
}

enum GhuriContrast {
    /// Whether black text reads better than white on `color` (WCAG contrast), with a dynamic colour resolved for `scheme`.
    static func darkText(on color: Color, in scheme: ColorScheme) -> Bool {
        let traits = UITraitCollection(userInterfaceStyle: scheme == .dark ? .dark : .light)
        let resolved = UIColor(color).resolvedColor(with: traits)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard resolved.getRed(&r, green: &g, blue: &b, alpha: &a) else { return false }
        return darkText(red: r, green: g, blue: b)
    }

    /// Black on this colour has more contrast than white (sRGB components 0…1).
    static func darkText(red: CGFloat, green: CGFloat, blue: CGFloat) -> Bool {
        func linear(_ c: CGFloat) -> CGFloat {
            let c = min(max(c, 0), 1)
            return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        let l = 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
        // Contrast with black (l + 0.05) / 0.05 against white 1.05 / (l + 0.05): equal at l ≈ 0.179.
        return (l + 0.05) * (l + 0.05) > 1.05 * 0.05
    }
}

private struct StyleKey: EnvironmentKey {
    static let defaultValue = GhuriChatStyle()
}

extension EnvironmentValues {
    /// The chat's look for the views inside.
    public var ghuriChatStyle: GhuriChatStyle {
        get { self[StyleKey.self] }
        set { self[StyleKey.self] = newValue }
    }
}

extension View {
    /// Changes the chat's look (level 1). An `accent` also tints every control of the chat.
    public func ghuriChatStyle(_ style: GhuriChatStyle) -> some View {
        environment(\.ghuriChatStyle, style).modifier(AccentTint(accent: style.accent))
    }
}

private struct AccentTint: ViewModifier {
    let accent: Color?
    func body(content: Content) -> some View {
        if let accent { content.tint(accent) } else { content }
    }
}
