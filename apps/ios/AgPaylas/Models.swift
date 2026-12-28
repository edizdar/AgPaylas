import Foundation

struct PeerInfo: Identifiable, Codable, Hashable {
    let id: String
    var name: String
    var platform: String
    var host: String
    var httpPort: Int
    var shareLabel: String
    var accessMode: String
    var version: String
    var lastSeen: Date
    var online: Bool

    var baseURL: String { "http://\(host):\(httpPort)" }
}

struct FileItem: Identifiable, Codable {
    var id: String { relativePath }
    let name: String
    let relativePath: String
    let isDir: Bool
    let size: Int64
    let modifiedAt: String
    let mimeType: String
    let editable: Bool
}

struct FileListResponse: Codable {
    let path: String
    let items: [FileItem]
}

struct PreviewResponse: Codable {
    let name: String
    let size: Int64
    let modifiedAt: String
    let mimeType: String
    let content: String
}

enum AppConfig {
    static let version = "1.0.2"
    static let discoveryPort: UInt16 = 45454
    static let defaultHTTPPort = 45455
    static let developer = "Erol Dizdar"
    static let developerURL = "https://www.eroldizdar.tr"
}
