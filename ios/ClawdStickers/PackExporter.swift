import Foundation
import UIKit

/// Native iOS pasteboard exporters for WhatsApp and Telegram.
enum PackExporter {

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
        var encoded: [[String: Any]] = []
        for (idx, s) in pack.stickers.enumerated() {
            onStatus("C++20 TGS (\(idx + 1)/\(pack.stickers.count))…")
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
                    "mime_type": "application/x-tgsticker",
                    "emojis": [s.emoji]
                ])
            }
        }
        let payload: [String: Any] = [
            "software": "ClawdStickers",
            "thumbnail": pack.trayPNG.base64EncodedString(),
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
