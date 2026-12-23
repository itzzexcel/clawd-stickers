import SwiftUI

struct ContentView: View {
    @State private var includeClawd400 = true
    @State private var includeClawdMoji = true
    @State private var isLoading = false
    @State private var status = ""
    @State private var packs: [IOSStickerPack] = []
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Clawd Stickers")
                                .font(.title2.bold())
                            Text(CoreBridge.version)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text("\(packs.count) packs")
                            .font(.caption.weight(.medium))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Color(.secondarySystemBackground))
                            .clipShape(Capsule())
                    }

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Official Sources")
                            .font(.subheadline.weight(.semibold))
                        Toggle("Clawd 400 · CC BY 4.0", isOn: $includeClawd400)
                        Toggle("ClawdMoji · MIT", isOn: $includeClawdMoji)

                        Button {
                            Task { await loadPacks() }
                        } label: {
                            Text(isLoading ? status : "Download & Process on Device")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.primary)
                        .disabled(isLoading || (!includeClawd400 && !includeClawdMoji))
                    }
                    .padding(14)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(Color(.separator).opacity(0.45), lineWidth: 1)
                    )

                    if let errorMessage {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }

                    ForEach(packs) { pack in
                        NavigationLink {
                            PackPreviewView(pack: pack)
                        } label: {
                            HStack(spacing: 12) {
                                if let tray = UIImage(data: pack.trayPNG) {
                                    Image(uiImage: tray)
                                        .resizable()
                                        .scaledToFit()
                                        .frame(width: 44, height: 44)
                                        .background(Color(.tertiarySystemBackground))
                                        .clipShape(RoundedRectangle(cornerRadius: 10))
                                }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(pack.name)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(.primary)
                                    Text("\(pack.stickers.count) stickers · \(pack.sourceName)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .padding(12)
                            .background(Color(.secondarySystemBackground))
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                            .overlay(
                                RoundedRectangle(cornerRadius: 12)
                                    .stroke(Color(.separator).opacity(0.45), lineWidth: 1)
                            )
                        }
                    }
                }
                .padding()
            }
        }
    }

    private func loadPacks() async {
        isLoading = true
        errorMessage = nil
        do {
            packs = try await SourceDownloader.downloadAndProcess(
                includeClawd400: includeClawd400,
                includeClawdMoji: includeClawdMoji
            ) { msg in
                Task { @MainActor in status = msg }
            }
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
        status = ""
    }
}
