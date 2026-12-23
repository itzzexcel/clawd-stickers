import Foundation
import UIKit

struct OfficialTelegramPack: Identifiable {
    let id: String
    let title: String
    let subtitle: String
    let count: Int
    let url: String
}

struct TelegramBatch: Identifiable {
    let id: String
    let title: String
    let subtitle: String
    let stickers: [IOSStickerItem]
    let trayPNG: Data
}

/// Native iOS pasteboard exporters for WhatsApp and Telegram.
/// Telegram limits animated (.tgs) sticker packs to 50 stickers each (200 is for Custom Emoji).
enum PackExporter {

    static let maxTelegramAnimatedStickers = 50

    static let officialTelegramPacks: [OfficialTelegramPack] = [
        OfficialTelegramPack(
            id: "official_tg_1",
            title: "Clawd 400 · 1/4",
            subtitle: "120 animated · Video loops, Summer, Feelings",
            count: 120,
            url: "https://t.me/addstickers/clawd_400_1_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id: "official_tg_2",
            title = "Clawd 400 · 2/4",
            subtitle: "120 animated · Daily life, Coding, Sports",
            count: 120,
            url: "https://t.me/addstickers/clawd_400_2_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id: "official_tg_3",
            title: "Clawd 400 · 3/4",
            subtitle: "120 animated · Sports, Costumes, Seasons",
            count = 120,
            url: "https://t.me/addstickers/clawd_400_3_by_Clawd_stickers_exc_bot"
        ),
        OfficialTelegramPack(
            id: "official_tg_4",
            title: "Clawd 400 · 4/4 + ClawdMoji",
            subtitle: "48 animated · Seasons & ClawdMoji",
            count: 48,
            url: "https://t.me/addstickers/clawd_400_4_by_Clawd_stickers_exc_bot"
        )
    ]

    static func buildTelegramBatches(
        from packs: [IOSStickerPack],
        maxPerPack: Int = maxTelegramAnimatedStickers
    ) -> [TelegramBatch] {
        var flat: [(String, IOSStickerItem, Data)] = []
        for p in packs {
            let cleanTheme = p.name
                .replacingOccurrences(of: "Clawd - ", with: "")
                .replacingOccurrences(of: #"\s*\d+/\d+"#, with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespaces)
            for s in p.stickers {
                flat.append((cleanTheme.isEmpty ? p.name : cleanTheme, s, p.trayPNG))
            }
        }
        guard !flat.isEmpty else { return [] }

        var batches: [TelegramBatch] = []
        let totalBatches = Int(ceil(Double(flat.count) / Double(maxPerPack)))
        for idx in 0..<totalBatches {
            let start = idx * maxPerPack
            let end = min(flat.count, start + maxPerPack)
            let chunk = Array(flat[start..<end])
            var seen: [String] = []
            for item in chunk where !seen.contains(item.0) {
                seen.append(item.0)
            }
            let summary = seen.count <= 3
                ? seen.joined(separator: ", ")
                : seen.prefix(3).joined(separator: ", ") + " +\(seen.count - 3)"
            batches.append(TelegramBatch(
                id: String(format: "tg_batch_%02d", idx + 1),
                title: "Telegram Pack \(idx + 1)/\(totalBatches)",
                subtitle: "\(chunk.count) stickers · \(summary)",
                stickers: chunk.map { $0.1 },
                trayPNG: chunk[0].2
            ))
        }
        return batches
    }

    static func exportToWhatsApp(_ pack: IOSStickerPack) throws {
        let payload: [String: Any] = [
            "identifier": pack.id,
            "name": pack.name,
            "publisher": pack.publisher,
            "tray_image": pack.trayPNG.base64EncodedString(),
            "animated_sticker_pack": true,
            "stickers": pack.stickers.map { s in
                [
                    "image_data": s.webpData.base64EncodedString(),
                    "emojis": [s.emoji]
                ] as [String: Any]
            }
        ]
        let json = try JSONSerialization.data(withJSONObject: payload, options: [])
        UIPasteboard.general.setItems(
            [["net.whatsapp.thirdparty.sticker-pack": json]],
            options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(60)]
        )
        if let url = URL(string: "whatsapp://stickerPack") {
            UIApplication.shared.open(url)
        }
    }

    static func exportToTelegram(_ pack: IOSStickerPack, onStatus: @escaping (String) -> Void) async throws {
        try await exportStickersToTelegram(pack.stickers, trayPNG: pack.trayPNG, onStatus: onStatus)
    }

    static func exportBatchToTelegram(_ batch: TelegramBatch, onStatus: @escaping (String) -> Void) async throws {
        try await exportStickersToTelegram(batch.stickers, trayPNG: batch.trayPNG, onStatus: onStatus)
    }

    private static func exportStickersToTelegram(
        _ stickers: [IOSStickerItem],
        trayPNG: Data,
        onStatus: @escaping (String) -> Void
    ) async throws {
        var encoded: [[String: Any]] = []
        for (idx, s) in stickers.enumerated() {
            onStatus("C++20 TGS (\(idx + 1)/\(stickers.count))…")
            let raw = try Data(contentsOf: s.sourceURL)
            let tgs: Data?
            if s.sourceURL.pathExtension.lowercased() == "gif" {
                tgs = CoreBridge.gifToTGS(raw)
            } else if let img = UIImage(data: raw) {
                tgs = CoreBridge.imageToTGS(img)
            } else {
                tgs = nil
            }
            if let tgs {
                encoded.append([
                    "data": tgs.base64EncodedString(),
                    "mimeType": "application/x-tgsticker",
                    "emojis": [s.emoji]
                ])
            }
        }
        let payload: [String: Any] = [
            "software": "ClawdStickers",
            "thumbnail": trayPNG.base64EncodedString(),
            "isAnimated": true,
            "isVideo": false,
            "stickers": encoded
        ]
        let json = try JSONSerialization.data(withJSONObject: payload, options: [])
        await MainActor.run {
            UIPasteboard.general.setItems(
                [["org.telegram.third-party.stickerset": json]],
                options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(60)]
            )
            if let url = URL(string: "tg://importStickers") {
                UIApplication.shared.open(url)
            }
        }
    }
}
