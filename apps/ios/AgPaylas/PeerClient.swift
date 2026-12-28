import Foundation
import Combine

final class PeerClient: ObservableObject {
    @Published var peers: [PeerInfo] = []
    @Published var language: String = "tr"

    let deviceId: String = {
        let key = "agpaylas_device_id"
        if let saved = UserDefaults.standard.string(forKey: key) { return saved }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: key)
        return id
    }()

    func tr(_ turkish: String, _ english: String) -> String {
        language == "en" ? english : turkish
    }

    func connectManual(address: String) async throws -> PeerInfo {
        let clean = address
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "http://", with: "")
            .replacingOccurrences(of: "https://", with: "")
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let parts = clean.split(separator: ":")
        let host = String(parts.first ?? "")
        let port = parts.count > 1 ? (Int(parts[1]) ?? AppConfig.defaultHTTPPort) : AppConfig.defaultHTTPPort

        guard let url = URL(string: "http://\(host):\(port)/api/peers/hello") else {
            throw URLError(.badURL)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let payload: [String: Any] = [
            "app": "agpaylas",
            "proto": 1,
            "id": deviceId,
            "name": "iOS",
            "platform": "ios",
            "httpPort": AppConfig.defaultHTTPPort,
            "shareLabel": "iOS",
            "accessMode": "read_only",
            "version": AppConfig.version
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, _) = try await URLSession.shared.data(for: req)
        let dict = try JSONSerialization.jsonObject(with: data) as? [String: Any] ?? [:]
        let peer = PeerInfo(
            id: dict["id"] as? String ?? UUID().uuidString,
            name: dict["name"] as? String ?? host,
            platform: dict["platform"] as? String ?? "other",
            host: host,
            httpPort: dict["httpPort"] as? Int ?? port,
            shareLabel: dict["shareLabel"] as? String ?? "Shared",
            accessMode: dict["accessMode"] as? String ?? "full",
            version: dict["version"] as? String ?? "1.0.1",
            lastSeen: Date(),
            online: true
        )
        await MainActor.run {
            if let idx = peers.firstIndex(where: { $0.id == peer.id }) {
                peers[idx] = peer
            } else {
                peers.append(peer)
            }
        }
        return peer
    }

    private static func queryValue(_ s: String) -> String {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }

    func listFiles(baseURL: String, path: String) async throws -> [FileItem] {
        let encoded = Self.queryValue(path)
        guard let url = URL(string: "\(baseURL)/api/files?path=\(encoded)") else { throw URLError(.badURL) }
        let (data, _) = try await URLSession.shared.data(from: url)
        let res = try JSONDecoder().decode(FileListResponse.self, from: data)
        return res.items.sorted {
            if $0.isDir != $1.isDir { return $0.isDir && !$1.isDir }
            return $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }

    func readText(baseURL: String, path: String) async throws -> PreviewResponse {
        let encoded = Self.queryValue(path)
        guard let url = URL(string: "\(baseURL)/api/files/preview?path=\(encoded)") else { throw URLError(.badURL) }
        let (data, _) = try await URLSession.shared.data(from: url)
        return try JSONDecoder().decode(PreviewResponse.self, from: data)
    }

    func saveText(baseURL: String, path: String, content: String, expectedMtime: String) async throws -> Int {
        let encoded = Self.queryValue(path)
        guard let url = URL(string: "\(baseURL)/api/files/content?path=\(encoded)") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = "PUT"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: [
            "content": content,
            "expectedMtime": expectedMtime
        ])
        let (_, resp) = try await URLSession.shared.data(for: req)
        return (resp as? HTTPURLResponse)?.statusCode ?? 500
    }
}
