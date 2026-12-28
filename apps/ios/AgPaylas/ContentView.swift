import SwiftUI

struct ContentView: View {
    @StateObject private var client = PeerClient()
    @State private var manualAddr = ""
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            List {
                Section(client.tr("IP ile Bağlan (PIN yok)", "Connect by IP (No PIN)")) {
                    HStack {
                        TextField("192.168.1.103:45455", text: $manualAddr)
                            .keyboardType(.URL)
                            .autocorrectionDisabled()
                        Button(client.tr("Bağlan", "Connect")) {
                            Task {
                                do {
                                    _ = try await client.connectManual(address: manualAddr)
                                    manualAddr = ""
                                    errorMessage = nil
                                } catch {
                                    errorMessage = error.localizedDescription
                                }
                            }
                        }
                    }
                    if let errorMessage {
                        Text(errorMessage).font(.caption).foregroundColor(.red)
                    }
                }

                Section(client.tr("Eşleşen Cihazlar", "Paired Devices")) {
                    if client.peers.isEmpty {
                        Text(client.tr("Henüz cihaz yok. Windows, Linux, macOS veya Android cihazın IP:Port adresini ekleyin.", "No devices yet. Add the IP:Port of a Windows, Linux, macOS, or Android device."))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(client.peers) { peer in
                            NavigationLink(destination: FileBrowserView(client: client, peer: peer, path: "")) {
                                VStack(alignment: .leading) {
                                    Text(peer.name).font(.headline)
                                    Text("\(peer.host):\(peer.httpPort) · \(peer.shareLabel)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }

                Section {
                    VStack(alignment: .center, spacing: 4) {
                        Text("AğPaylaş v\(AppConfig.version) · MIT License").font(.caption)
                        Link("\(AppConfig.developer) (\(AppConfig.developerURL))", destination: URL(string: AppConfig.developerURL)!)
                            .font(.caption2)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            .navigationTitle("AğPaylaş")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(client.language == "tr" ? "TR" : "EN") {
                        client.language = client.language == "tr" ? "en" : "tr"
                    }
                }
            }
        }
    }
}

struct FileBrowserView: View {
    @ObservedObject var client: PeerClient
    let peer: PeerInfo
    let path: String
    @State private var items: [FileItem] = []

    var body: some View {
        List(items) { item in
            if item.isDir {
                NavigationLink(destination: FileBrowserView(client: client, peer: peer, path: item.relativePath)) {
                    Label(item.name, systemImage: "folder")
                }
            } else if item.editable {
                NavigationLink(destination: TextEditorView(client: client, baseURL: peer.baseURL, item: item)) {
                    Label(item.name, systemImage: "doc.text")
                }
            } else {
                HStack {
                    Label(item.name, systemImage: "doc")
                    Spacer()
                    if let encoded = item.relativePath.addingPercentEncoding(withAllowedCharacters: CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))),
                       let url = URL(string: "\(peer.baseURL)/api/files/download?path=\(encoded)") {
                        Link(client.tr("İndir", "Download"), destination: url).font(.caption)
                    }
                }
            }
        }
        .navigationTitle(path.isEmpty ? peer.name : (path.split(separator: "/").last.map(String.init) ?? peer.name))
        .task {
            if let loaded = try? await client.listFiles(baseURL: peer.baseURL, path: path) {
                items = loaded
            }
        }
    }
}

struct TextEditorView: View {
    @ObservedObject var client: PeerClient
    let baseURL: String
    let item: FileItem
    @State private var content = ""
    @State private var mtime = ""
    @State private var status = ""

    var body: some View {
        VStack {
            TextEditor(text: $content)
                .font(.system(.body, design: .monospaced))
                .padding(8)
            if !status.isEmpty {
                Text(status).font(.caption).padding(.bottom, 6)
            }
        }
        .navigationTitle(item.name)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(client.tr("Kaydet", "Save")) {
                    Task {
                        let code = (try? await client.saveText(baseURL: baseURL, path: item.relativePath, content: content, expectedMtime: mtime)) ?? 500
                        status = code == 200
                            ? client.tr("Kaydedildi.", "Saved.")
                            : (code == 409 ? client.tr("Dosya başka cihazda değişti!", "File modified elsewhere!") : "HTTP \(code)")
                    }
                }
            }
        }
        .task {
            if let p = try? await client.readText(baseURL: baseURL, path: item.relativePath) {
                content = p.content
                mtime = p.modifiedAt
            }
        }
    }
}
