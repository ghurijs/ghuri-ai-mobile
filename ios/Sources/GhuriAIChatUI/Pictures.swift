// Pictures whose bytes come from outside: a sent photo's thumbnail (https from the product's host) and a tool's
// picture (base64 from the core). Both are untrusted: downloads are https only, never redirected, and capped; a
// picture claiming too many pixels is not decoded at all; everything is decoded off the main thread and only at the
// size it is shown at. The cache is in memory only.
import ImageIO
import SwiftUI
import UIKit
import UniformTypeIdentifiers

public enum GhuriPictures {
    /// At most this many bytes are read from a thumbnail URL.
    public static let maxDownload = 8 * 1024 * 1024
    /// At most this many base64 characters are decoded (about 9 MB of image).
    public static let maxBase64 = 12 * 1024 * 1024
    /// A picture claiming more pixels than this is not decoded at all (a decompression bomb).
    public static let maxPixels = 50 * 1000 * 1000
    /// The longest edge a picture is decoded at: enough for the full-screen view on a phone.
    public static let maxEdge = 1280

    static let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.totalCostLimit = 16 * 1024 * 1024
        return c
    }()

    /// Forgets every picture held in memory. The screen calls it when it is given another chat; an app calls it on
    /// sign-out, so the next person never sees the last one's pictures.
    public static func clear() {
        cache.removeAllObjects()
    }

    /// Whether a thumbnail URL may be fetched: https only (Ghuri AI accepts only the product's own hosts for it).
    public static func allowed(_ url: String) -> URL? {
        guard let u = URL(string: url), u.scheme?.lowercased() == "https", u.host?.isEmpty == false else { return nil }
        return u
    }

    /// Decodes at most `maxEdge` on the longest side, applying the orientation; nil for an unreadable picture or
    /// one with too many pixels. Never decodes the full picture first. Call off the main thread.
    public static func decode(_ data: Data, maxEdge: Int = maxEdge) -> UIImage? {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let source = CGImageSourceCreateWithData(data as CFData, options),
              let size = dimensions(source), allowedPixels(size.0, size.1)
        else { return nil }
        let (w, h) = size
        let thumb: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: max(1, min(maxEdge, max(w, h))),
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, thumb as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }

    /// The pixel size a picture's header claims, read without decoding it.
    static func dimensions(_ source: CGImageSource) -> (Int, Int)? {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        guard CGImageSourceGetCount(source) > 0,
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, options) as? [CFString: Any],
              let w = (props[kCGImagePropertyPixelWidth] as? NSNumber)?.intValue,
              let h = (props[kCGImagePropertyPixelHeight] as? NSNumber)?.intValue
        else { return nil }
        return (w, h)
    }

    /// Whether a picture of `w` × `h` may be decoded at all.
    static func allowedPixels(_ w: Int, _ h: Int) -> Bool {
        w > 0 && h > 0 && !w.multipliedReportingOverflow(by: h).overflow && w * h <= maxPixels
    }

    /// A tool's base64 picture, with the same caps. Call off the main thread.
    public static func decodeBase64(_ text: String, maxEdge: Int = maxEdge) -> UIImage? {
        guard text.utf8.count <= maxBase64, let data = Data(base64Encoded: text, options: .ignoreUnknownCharacters) else { return nil }
        return decode(data, maxEdge: maxEdge)
    }

    /// Fetches a thumbnail: https only, no redirect, at most `maxDownload` bytes, status 200 only. Nil when it fails.
    public static func load(_ url: String, session: URLSession = GhuriPictures.session) async -> UIImage? {
        if let hit = cache.object(forKey: url as NSString) { return hit }
        guard let u = allowed(url) else { return nil }
        guard let data = await download(u, session: session) else { return nil }
        let image = await Task.detached(priority: .utility) { decode(data) }.value
        if let image { cache.setObject(image, forKey: url as NSString, cost: cost(image)) }
        return image
    }

    /// The body of a 200 answer, or nil as soon as it passes `limit` bytes (or the answer is anything else).
    static func download(_ url: URL, session: URLSession, limit: Int = maxDownload) async -> Data? {
        do {
            var request = URLRequest(url: url)
            request.cachePolicy = .reloadIgnoringLocalCacheData
            let (bytes, response) = try await session.bytes(for: request)
            guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                  http.url?.scheme?.lowercased() == "https" else { return nil }
            if http.expectedContentLength > Int64(limit) { return nil }
            var data = Data()
            data.reserveCapacity(Int(min(max(http.expectedContentLength, 0), Int64(limit))))
            var chunk = [UInt8]()
            chunk.reserveCapacity(16 * 1024)
            for try await byte in bytes {
                chunk.append(byte)
                if chunk.count == 16 * 1024 {
                    data.append(contentsOf: chunk)
                    chunk.removeAll(keepingCapacity: true)
                    if data.count > limit { return nil }
                }
            }
            data.append(contentsOf: chunk)
            return data.count > limit ? nil : data
        } catch {
            return nil
        }
    }

    private static func cost(_ image: UIImage) -> Int {
        guard let cg = image.cgImage else { return 1 }
        return cg.bytesPerRow * cg.height
    }

    /// No disk cache, no cookies, no redirects, the core's timeouts.
    public static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.httpShouldSetCookies = false
        return URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
    }()

    /// Refuses every redirect: the 3xx itself is the answer, and it is not a picture.
    final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }
}

/// A picture from a URL (https) or base64, with a placeholder while it loads or when it cannot.
struct PictureView: View {
    enum Origin: Equatable {
        case url(String?)
        case base64(String)
    }

    let origin: Origin
    let description: String
    var size: CGFloat = 96
    var onOpen: ((UIImage) -> Void)?
    @State private var image: UIImage?
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: style.photoRadius, style: .continuous)
        Group {
            if let image {
                Button { onOpen?(image) } label: {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: size, height: size)
                        .clipShape(shape)
                }
                .buttonStyle(.plain)
                .disabled(onOpen == nil)
                .accessibilityAddTraits(.isImage)
            } else {
                shape.fill(style.colors.photoPlaceholder)
                    .frame(width: size, height: size)
                    .overlay(Image(systemName: "photo").font(.title2).foregroundStyle(style.colors.muted))
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(description)
        .accessibilityAddTraits(image != nil && onOpen != nil ? .isButton : [])
        .accessibilityAction { if let image { onOpen?(image) } }
        .task(id: origin) {
            switch origin {
            case let .url(url):
                guard let url else { image = nil; return }
                if let hit = GhuriPictures.cache.object(forKey: url as NSString) { image = hit; return }
                image = await GhuriPictures.load(url)
            case let .base64(data):
                image = await Task.detached(priority: .utility) { GhuriPictures.decodeBase64(data) }.value
            }
        }
    }
}

/// A picture over the whole screen, closed with the button.
struct FullScreenPicture: View {
    let image: UIImage
    let description: String
    let closeLabel: String
    let onClose: () -> Void

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            Image(uiImage: image).resizable().scaledToFit()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityLabel(description)
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(.white.opacity(0.18)))
            }
            .accessibilityLabel(closeLabel)
            .padding()
        }
    }
}

/// An image opened full screen.
struct OpenedPicture: Identifiable {
    let id = UUID()
    let image: UIImage
    let description: String
}
