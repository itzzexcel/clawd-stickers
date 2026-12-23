import SwiftUI

struct PackPreviewView: View {
    let pack: IOSStickerPack
    @State private var selected: IOSStickerItem?
    @State private var statusText: String?
    @State private var isExporting = false

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 4)

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                LazyVGrid(columns: columns, spacing: 8) {
                    ForEach(pack.stickers) { sticker in
                        Button {
                            selected = sticker
                        } label: {
                            VStack(spacing: 4) {
                                if let img = UIImage(data: sticker.webpData) {
                                    Image(uiImage: img)
                                        .resizable()
                                        .scaledToFit()
                                        .frame(height: 60)
                                }
                                Text(sticker.name)
                                    .font(.caption2)
                                    .lineLimit(1)
                                    .foregroundStyle(.secondary)
                            }
                            .padding(6)
                            .frame(maxWidth: .infinity)
                            .background(Color(.secondarySystemBackground))
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .stroke(Color(.separator).opacity(0.5), lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding()
            }

            Divider()

            VStack(spacing: 8) {
                if let statusText {
                    Text(statusText)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                HStack(spacing: 8) {
                    Button {
                        try? PackExporter.exportToWhatsApp(pack)
                    } label: {
                        Text("Add to WhatsApp")
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.primary)

                    Button {
                        Task {
                            isExporting = true
                            try? await PackExporter.exportToTelegram(pack) { msg in
                                Task { @MainActor in statusText = msg }
                            }
                            isExporting = false
                            statusText = nil
                        }
                    } label: {
                        Text("Telegram (.tgs)")
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.bordered)
                    .disabled(isExporting)
                }
            }
            .padding()
        }
        .navigationTitle(pack.name)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $selected) { sticker in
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
    }
}
