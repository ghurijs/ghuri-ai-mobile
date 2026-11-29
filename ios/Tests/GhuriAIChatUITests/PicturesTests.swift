// The limits on pictures from outside: https only, no redirect, capped downloads, refused pixel counts, decoding at
// the shown size, capped base64. No test reaches the network: downloads are answered by a URLProtocol stub.
import ImageIO
import UIKit
import XCTest
@testable import GhuriAIChatUI

final class PicturesTests: XCTestCase {
    func testOnlyHttpsUrlsAreFetched() {
        XCTAssertNotNil(GhuriPictures.allowed("https://admin.gogarage.app/media/t/1.jpg"))
        XCTAssertNil(GhuriPictures.allowed("http://admin.gogarage.app/media/t/1.jpg"))
        XCTAssertNil(GhuriPictures.allowed("file:///etc/passwd"))
        XCTAssertNil(GhuriPictures.allowed("data:image/png;base64,AAAA"))
        XCTAssertNil(GhuriPictures.allowed("javascript:alert(1)"))
        XCTAssertNil(GhuriPictures.allowed("https://"))
        XCTAssertNil(GhuriPictures.allowed("not a url"))
    }

    func testAPictureIsDecodedAtMostAtTheShownSize() throws {
        let data = try XCTUnwrap(Self.jpeg(width: 3000, height: 2000))
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        XCTAssertEqual(GhuriPictures.dimensions(source)?.0, 3000, "the size is read from the header, before decoding")
        XCTAssertEqual(GhuriPictures.dimensions(source)?.1, 2000)
        let image = try XCTUnwrap(GhuriPictures.decode(data, maxEdge: 1280))
        XCTAssertEqual(max(image.size.width, image.size.height) * image.scale, 1280, accuracy: 1)
        let small = try XCTUnwrap(GhuriPictures.decode(data, maxEdge: 192))
        XCTAssertLessThanOrEqual(max(small.size.width, small.size.height) * small.scale, 192)
    }

    func testAPictureClaimingTooManyPixelsIsNotDecoded() {
        // A PNG whose header says 10,000 × 10,000 (100 million pixels), with almost no data: refused from the header.
        let bomb = Self.pngHeader(width: 10_000, height: 10_000)
        XCTAssertFalse(GhuriPictures.allowedPixels(10_000, 10_000))
        XCTAssertTrue(GhuriPictures.allowedPixels(8_000, 6_000))
        XCTAssertFalse(GhuriPictures.allowedPixels(Int.max, 2))
        XCTAssertNil(GhuriPictures.decode(bomb))
        XCTAssertNil(GhuriPictures.decode(Self.pngHeader(width: 60_000, height: 1_000)))
    }

    func testUnreadableBytesAreNotAPicture() {
        XCTAssertNil(GhuriPictures.decode(Data("<svg onload=alert(1)>".utf8)))
        XCTAssertNil(GhuriPictures.decode(Data()))
    }

    func testBase64IsCappedBeforeDecoding() throws {
        XCTAssertNil(GhuriPictures.decodeBase64(String(repeating: "A", count: GhuriPictures.maxBase64 + 4)))
        XCTAssertNil(GhuriPictures.decodeBase64("not base64 at all!"))
        let png = try XCTUnwrap(Self.jpeg(width: 40, height: 30))
        XCTAssertNotNil(GhuriPictures.decodeBase64(png.base64EncodedString()))
    }

    func testRedirectsAreRefused() {
        let delegate = GhuriPictures.NoRedirects()
        let response = HTTPURLResponse(url: URL(string: "https://a.example/x")!, statusCode: 302, httpVersion: nil, headerFields: ["Location": "https://b.example/y"])!
        var followed: URLRequest? = URLRequest(url: URL(string: "about:blank")!)
        delegate.urlSession(.shared, task: URLSession.shared.dataTask(with: URL(string: "https://a.example/x")!),
                            willPerformHTTPRedirection: response, newRequest: URLRequest(url: URL(string: "https://b.example/y")!)) { followed = $0 }
        XCTAssertNil(followed)
    }

    func testADownloadOverTheCapIsDropped() async {
        Stub.body = Data(count: 64 * 1024)
        Stub.status = 200
        Stub.length = nil
        let url = URL(string: "https://admin.gogarage.app/t/big.jpg")!
        let small = await GhuriPictures.download(url, session: Stub.session, limit: 128 * 1024)
        XCTAssertEqual(small?.count, 64 * 1024)
        let dropped = await GhuriPictures.download(url, session: Stub.session, limit: 32 * 1024)
        XCTAssertNil(dropped)
    }

    func testADeclaredLengthOverTheCapIsDroppedBeforeReading() async {
        Stub.body = Data(count: 10)
        Stub.status = 200
        Stub.length = "999999999"
        let data = await GhuriPictures.download(URL(string: "https://admin.gogarage.app/t/x.jpg")!, session: Stub.session, limit: 1024)
        XCTAssertNil(data)
    }

    func testOnlyA200IsAPicture() async {
        Stub.body = Data(count: 10)
        Stub.length = nil
        for status in [204, 301, 302, 404, 500] {
            Stub.status = status
            let data = await GhuriPictures.download(URL(string: "https://admin.gogarage.app/t/x.jpg")!, session: Stub.session)
            XCTAssertNil(data, "status \(status)")
        }
    }

    func testLoadRefusesPlainHttpWithoutAsking() async {
        Stub.requests = 0
        let image = await GhuriPictures.load("http://admin.gogarage.app/t/x.jpg", session: Stub.session)
        XCTAssertNil(image)
        XCTAssertEqual(Stub.requests, 0)
    }

    // MARK: helpers

    static func jpeg(width: Int, height: Int) -> Data? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { ctx in
            UIColor.systemTeal.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        return image.jpegData(compressionQuality: 0.5)
    }

    /// The PNG signature and a header chunk claiming `width` × `height`, then the end chunk.
    static func pngHeader(width: UInt32, height: UInt32) -> Data {
        var d = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
        var ihdr = Data("IHDR".utf8)
        ihdr.append(contentsOf: withUnsafeBytes(of: width.bigEndian, Array.init))
        ihdr.append(contentsOf: withUnsafeBytes(of: height.bigEndian, Array.init))
        ihdr.append(contentsOf: [8, 6, 0, 0, 0])
        func chunk(_ body: Data) -> Data {
            var c = Data()
            c.append(contentsOf: withUnsafeBytes(of: UInt32(body.count - 4).bigEndian, Array.init))
            c.append(body)
            c.append(contentsOf: withUnsafeBytes(of: crc32(body).bigEndian, Array.init))
            return c
        }
        d.append(chunk(ihdr))
        d.append(chunk(Data("IEND".utf8)))
        return d
    }

    static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 { crc = (crc >> 1) ^ (0xEDB8_8320 & (0 &- (crc & 1))) }
        }
        return ~crc
    }
}

/// Answers every request with a fixed status and body, and counts requests. No network.
final class Stub: URLProtocol {
    nonisolated(unsafe) static var status = 200
    nonisolated(unsafe) static var body = Data()
    nonisolated(unsafe) static var length: String?
    nonisolated(unsafe) static var requests = 0

    static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Stub.self]
        return URLSession(configuration: config, delegate: GhuriPictures.NoRedirects(), delegateQueue: nil)
    }()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Stub.requests += 1
        var headers = ["Content-Type": "image/jpeg"]
        if let length = Stub.length { headers["Content-Length"] = length }
        let response = HTTPURLResponse(url: request.url!, statusCode: Stub.status, httpVersion: "HTTP/1.1", headerFields: headers)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Stub.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
