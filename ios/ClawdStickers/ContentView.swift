import SwiftUI

struct ContentView: View {
    @State private var includeClawd400 = true
    @State private var includeClawdMoji = true
    @State private var isLoading = false
    @State private var status = ""
    @State private var packs: [IOSStickerPack] = []
    @State private var selectedPreviewSticker: IOSStickerItem?
    @State private var showTelegramBatches = false
    @State private var tgStatus = ""
    @State private var isExportingTG = false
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

                    Button {
                        showTelegramBatches = true
                    } label: {
                        Text("Add to Telegram (4 packs · 1-tap)")
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.bordered)

                    if !packs.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 6) {
                                Circle().fill(.green).frame(width: 8, height: 8)
                                Text("Live Preview")
                                    .font(.subheadline.weight(.semibold))
                                Spacer()
                                Text("\(packs.reduce(0) { $0 + $1.stickers.count }) stickers · tap any")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 8) {
                                    ForEach(packs) { pack in
                                        if let featured = pack.stickers.first,
                                           let img = UIImage(data: featured.webpData) {
                                            Button {
                                                selectedPreviewSticker = featured
                                            } label: {
                                                VStack(spacing: 4) {
                                                    Image(uiImage: img)
                                                        .resizable()
                                                        .scaledToFit()
                                                        .frame(width: 58, height: 58)
                                                    Text(featured.name)
                                                        .font(.caption2)
                                                        .lineLimit(1)
                                                        .foregroundStyle(.secondary)
                                                }
                                                .padding(8)
                                                .frame(width: 84)
                                                .background(Color(.tertiarySystemBackground))
                                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                            }
                        }
                        .padding(12)
                        .background(Color(.secondarySystemBackground))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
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

                    if let ghUrl = URL(string: "https://github.com/itzzexcel/clawd-stickers") {
                        Link("Built by @itzzexcel · GitHub", destination: ghUrl)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.top, 8)
                    }
                }
                .padding()
            }
            .sheet(item: $selectedPreviewSticker) { sticker in
                VStack(spacing: 14) {
                    if let img = UIImage(data: sticker.webpData) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 220, height: 220)
                            .padding()
                            .background(Color(.secondarySystemBackground))
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                    }
                    Text("\(sticker.emoji)  \(sticker.name)")
                        .font(.headline)
                    Text("512×512 · Animated WebP · \(String(format: "%.1f KB", Double(sticker.webpData.count) / 1024.0))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(24)
                .presentationDetents([.medium])
            }
            .sheet(isPresented: $showTelegramBatches) {
                let batches = PackExporter.buildTelegramBatches(from: packs)
                NavigationStack {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("1-Tap Animated Packs (408 stickers)")
                                .font(.subheadline.weight(.semibold))
                            Text("No bot, no waiting — opens directly in Telegram / Nekogram.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            ForEach(PackExporter.officialTelegramPacks) { pack in
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(pack.title)
                                            .font(.subheadline.weight(.medium))
                                        Text(pack.subtitle)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    if let dest = URL(string: pack.url) {
                                        Link("Open", destination: dest)
                                            .buttonStyle(.borderedProminent)
                                            .tint(.primary)
                                    }
                                }
                                .padding(12)
                                .background(Color(.secondarySystemBackground))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }

                            if !batches.isEmpty {
                                Divider().padding(.vertical, 4)
                                Text("Local .tgs Batches (\(batches.count) × ≤50)")
                                    .font(.subheadline.weight(.semibold))
                                if !tgStatus.isEmpty {
                                    Text(tgStatus)
                                        .font(.caption.weight(.medium))
                                }
                                ForEach(batches) { batch in
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(batch.title)
                                                .font(.subheadline.weight(.medium))
                                            Text(batch.subtitle)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Button("Send") {
                                            Task {
                                                isExportingTG = true
                                                try? await PackExporter.exportBatchToTelegram(batch) { msg in
                                                    Task { @MainActor in tgStatus = msg }
                                                }
                                                isExportingTG = false
                                                tgStatus = ""
                                            }
                                        }
                                        .buttonStyle(.bordered)
                                        .disabled(isExportingTG)
                                    }
                                    .padding(12)
                                    .background(Color(.secondarySystemBackground))
                                    .clipShape(RoundedRectangle(cornerRadius: 10))
                                }
                            }
                        }
                        .padding()
                    }
                    .navigationTitle("Add to Telegram")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Close") { showTelegramBatches = false }
                        }
                    }
                }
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
