// GoGarageBD's API, as much as the demo needs (the same calls as the Android demo's GoGarage.kt): sign in by SMS code,
// and the Ghuri AI session endpoints, which take the person's JWT and the garage in X-Garage-Id.
//
// The JWT and the refresh token live in this object's memory only: never written to disk, the keychain or
// UserDefaults, never logged. Closing the app signs the demo out.
import Foundation

/// A refused or failed request. `detail` is the server's own sentence when it sent one.
struct GoGarageError: Error {
    let status: Int
    let code: String?
    let detail: String?
}

struct Membership: Decodable, Identifiable, Equatable {
    let garageId: Int64
    let garageName: String
    let role: String
    var id: Int64 { garageId }
}

struct Me: Decodable, Equatable {
    let id: Int64
    let name: String
    let memberships: [Membership]

    enum CodingKeys: String, CodingKey { case id, name, memberships }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(Int64.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        memberships = try c.decodeIfPresent([Membership].self, forKey: .memberships) ?? []
    }
}

/// The session Ghuri AI started, as GoGarageBD passes it on. Never printed.
struct AssistantSession: Decodable, CustomStringConvertible {
    let sessionId: String
    let sessionToken: String
    let expiresAt: String
    var description: String { "AssistantSession(\(sessionId), …)" }
}

actor GoGarage {
    private let baseURL: URL
    private let session: URLSession
    private var access: String?
    private var refresh: String?
    /// `en` or `bn`: the server's own messages come back in it.
    var language = "en"

    init(baseURL: URL = URL(string: "https://api.gogarage.app")!) {
        self.baseURL = baseURL
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        session = URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
    }

    func setLanguage(_ lang: String) { language = lang }

    var signedIn: Bool { access != nil }

    /// Sends the SMS code to `phone` (without a country code it is read as Bangladesh).
    func requestCode(phone: String) async throws {
        struct Sent: Decodable { let sent: Bool }
        _ = try JSONDecoder().decode(Sent.self, from: try await call("POST", "api/auth/otp/request/", body: ["phone": phone.trimmed]).1)
    }

    /// Signs in with the code; returns who signed in and their garages.
    func verify(phone: String, code: String) async throws -> Me {
        struct SignedIn: Decodable {
            let access: String
            let refresh: String
            let user: Me
        }
        let data = try await call("POST", "api/auth/otp/verify/", body: ["phone": phone.trimmed, "code": code.trimmed]).1
        let s = try JSONDecoder().decode(SignedIn.self, from: data)
        access = s.access
        refresh = s.refresh
        return s.user
    }

    /// Revokes the refresh token on the server (which also ends the person's assistant sessions), and forgets both.
    func signOut() async {
        let r = refresh
        access = nil
        refresh = nil
        if let r { _ = try? await call("POST", "api/auth/signout/", body: ["refresh": r]) }
    }

    func startSession(garage: Int64) async throws -> AssistantSession {
        try JSONDecoder().decode(AssistantSession.self, from: try await asMember(garage, "POST", "api/assistant/sessions/", body: [:]))
    }

    func refreshSession(garage: Int64, id: String) async throws {
        _ = try await asMember(garage, "POST", "api/assistant/sessions/\(segment(id))/refresh/", body: [:])
    }

    func endSession(garage: Int64, id: String) async throws {
        _ = try await asMember(garage, "DELETE", "api/assistant/sessions/\(segment(id))/", body: nil)
    }

    private func segment(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? ""
    }

    /// A call as the signed-in person; a refused token is refreshed once. Signed out → GhuriSignedOut.
    private func asMember(_ garage: Int64, _ method: String, _ path: String, body: [String: String]?) async throws -> Data {
        guard let stale = access else { throw GhuriSignedOut() }
        let (status, data) = try await call(method, path, body: body, auth: true, garage: garage, allow401: true)
        if status != 401 { return data }
        try await renew(stale)
        let (again, data2) = try await call(method, path, body: body, auth: true, garage: garage, allow401: true)
        if again == 401 { throw GhuriSignedOut() }
        return data2
    }

    private func renew(_ stale: String) async throws {
        if let a = access, a != stale { return }
        guard let r = refresh else { throw GhuriSignedOut() }
        struct Refreshed: Decodable {
            let access: String
            let refresh: String?
        }
        do {
            let data = try await call("POST", "api/auth/token/refresh/", body: ["refresh": r]).1
            let next = try JSONDecoder().decode(Refreshed.self, from: data)
            access = next.access
            if let n = next.refresh { refresh = n }
        } catch let e as GoGarageError where e.status == 401 || e.status == 400 {
            access = nil
            refresh = nil
            throw GhuriSignedOut()
        }
    }

    /// One request: https only, no redirect. A status that is not 2xx (or an allowed 401) throws.
    private func call(
        _ method: String, _ path: String, body: [String: String]?, auth: Bool = false, garage: Int64? = nil,
        allow401: Bool = false
    ) async throws -> (Int, Data) {
        let url = baseURL.appendingPathComponent(path)
        guard url.scheme == "https" else { throw GoGarageError(status: 0, code: "https", detail: nil) }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(language, forHTTPHeaderField: "Accept-Language")
        if auth, let access { request.setValue("Bearer \(access)", forHTTPHeaderField: "Authorization") }
        if let garage { request.setValue(String(garage), forHTTPHeaderField: "X-Garage-Id") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw GoGarageError(status: 0, code: "offline", detail: nil)
        }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if (200..<300).contains(status) || (allow401 && status == 401) { return (status, data) }
        throw Self.failure(status, data)
    }

    /// `{ detail, code }`, or a field error `{ phone: ["…"] }`.
    private static func failure(_ status: Int, _ data: Data) -> GoGarageError {
        let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        let detail = obj?["detail"] as? String ?? obj?.values.lazy.compactMap { ($0 as? [Any])?.first as? String }.first
        return GoGarageError(status: status, code: obj?["code"] as? String, detail: detail)
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }
}

private extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
