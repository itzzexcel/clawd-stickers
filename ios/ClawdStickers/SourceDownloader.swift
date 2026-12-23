import Foundation
import UIKit
import ZIPFoundation

struct IOSStickerItem: Identifiable, Hashable {
    let id: String
    let name: String
    let emoji: String
    let webpData: Data
    let sourceURL: URL
}

struct IOSStickerPack: Identifiable {
    let id: String
    let name: String
    let publisher: String
    let sourceName: String
    let trayPNG: Data
    let stickers: [IOSStickerItem]
}

enum SourceDownloader {

    private static let clawd400URL = URL(string: "https://github.com/khiqwq/clawd-400/archive/refs/heads/main.zip")!
    private static let clawdMojiURL = URL(string: "https://github.com/afspies/ClawdMoji/releases/download/v1.0.0/clawdmoji-pack.zip")!

    private static let themeLabels: [String: String] = [
        "video": "Video loops", "summer": "Summer", "emotions": "Feelings", "life": "Daily life",
        "dev": "Coding", "sports": "Sports", "costumes": "Costumes", "seasons": "Seasons"
    ]

    private static let themeEmojis: [String: String] = [
        "video": "🎬", "summer": "☀️", "emotions": "😊", "life": "🏠",
        "dev": "💻", "sports": "⚽", "costumes": "🎭", "seasons": "🎉"
    ]

    static func downloadAndProcess(
        includeClawd400: Bool,
        includeClawdMoji: Bool,
        onStatus: @escaping (String) -> Void
    ) async throws -> [IOSStickerPack] {
        let fm = FileManager.default
        let workDir = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("clawd_work", isDirectory: true)
        try? fm.removeItem(at: workDir)
        try fm.createDirectory(at: workDir, withIntermediateDirectories: true)

        var packs: [IOSStickerPack] = []
        var seq = 1

        if includeClawd400 {
            onStatus("Downloading Clawd 400…")
            let (zipURL, _) = try await URLSession.shared.download(from: clawd400URL)
            let extractDir = workDir.appendingPathComponent("clawd400", isDirectory: true)
            try fm.unzipItem(at: zipURL, to: extractDir)

            let roots = try fm.contentsOfDirectory(at: extractDir, includingPropertiesForKeys: nil)
            let root = roots.first ?? extractDir
            let manifestData = try Data(contentsOf: root.appendingPathComponent("manifest.json"))
            guard let jsonArr = try JSONSerialization.jsonObject(with: manifestData) as? [[String: Any]] else {
                throw NSError(domain: "Clawd", code: 1, userInfo: [NSLocalizedDescriptionKey: "Invalid manifest.json"])
            }

            var themeOrder: [String] = []
            var byTheme: [String: [[String: Any]]] = [:]
            for item in jsonArr {
                let tid: String
                if let themeObj = item["theme"] as? [String: Any], let id = themeObj["id"] as? String {
                    tid = id
                } else if let themeStr = item["theme"] as? String {
                    tid = themeStr
                } else {
                    continue
                }
                if byTheme[tid] == nil {
                    themeOrder.append(tid)
                    byTheme[tid] = []
                }
                byTheme[tid]?.append(item)
            }

            for tid in themeOrder {
                let items = byTheme[tid] ?? []
                let numParts = Int(ceil(Double(items.count) / 30.0))
                let base = items.count / max(1, numParts)
                let rem = items.count % max(1, numParts)
                var offset = 0
                for part in 0..<numParts {
                    let count = base + (part < rem ? 1 : 0)
                    let chunk = Array(items[offset..<(offset + count)])
                    offset += count

                    let themeEn: String
                    if let firstTheme = chunk.first?["theme"] as? [String: Any],
                       let en = firstTheme["en"] as? String {
                        themeEn = en
                    } else {
                        themeEn = themeLabels[tid] ?? tid.capitalized
                    }
                    let title = numParts == 1 ? "Clawd - \(themeEn)" : "Clawd - \(themeEn) \(part + 1)/\(numParts)"
                    let emoji = themeEmojis[tid] ?? "😊"

                    var stickers: [IOSStickerItem] = []
                    var trayData = Data()
                    for (i, entry) in chunk.enumerated() {
                        guard let rel = entry["file"] as? String else { continue }
                        let slug = (entry["slug"] as? String) ?? "sticker_\(i)"
                        let enName = (entry["name"] as? [String: Any])?["en"] as? String
                            ?? (entry["en"] as? String)
                            ?? slug
                        let fileURL = root.appendingPathComponent(rel)
                        guard FileManager.default.fileExists(atPath: fileURL.path) else { continue }
                        let gifData = try Data(contentsOf: fileURL)
                        onStatus("C++20 libwebp: \(enName)…")
                        guard let webp = CoreBridge.gifToAnimatedWebP(gifData) else { continue }
                        if trayData.isEmpty, let bestImg = CoreBridge.gifBestFrameImage(gifData),
                           let png = CoreBridge.makeTrayPNG(from: bestImg) {
                            trayData = png
                        }
                        stickers.append(IOSStickerItem(id: "\(seq)_\(slug)", name: enName, emoji: emoji, webpData: webp, sourceURL: fileURL))
                    }
                    if stickers.count >= 3 {
                        packs.append(IOSStickerPack(
                            id: String(format: "clawd_%02d_%@", seq, tid),
                            name: title,
                            publisher: "Clawd 400 by 风花叶 — CC BY 4.0",
                            sourceName: "Clawd 400",
                            trayPNG: trayData,
                            stickers: stickers
                        ))
                        seq += 1
                    }
                }
            }
        }

        if includeClawdMoji {
            onStatus("Downloading ClawdMoji…")
            let (zipURL, _) = try await URLSession.shared.download(from: clawdMojiURL)
            let extractDir = workDir.appendingPathComponent("clawdmoji", isDirectory: true)
            try fm.unzipItem(at: zipURL, to: extractDir)
            let files = try fm.contentsOfDirectory(at: extractDir, includingPropertiesForKeys: nil)
                .filter { ["gif", "png"].contains($0.pathExtension.lowercased()) }
                .sorted { $0.lastPathComponent < $1.lastPathComponent }

            var stickers: [IOSStickerItem] = []
            var trayData = Data()
            for f in files {
                let raw = try Data(contentsOf: f)
                let slug = f.deletingPathExtension().lastPathComponent
                onStatus("C++20 libwebp: \(slug)…")
                let webp: Data?
                if f.pathExtension.lowercased() == "gif" {
                    webp = CoreBridge.gifToAnimatedWebP(raw)
                    if trayData.isEmpty, let best = CoreBridge.gifBestFrameImage(raw),
                       let png = CoreBridge.makeTrayPNG(from: best) {
                        trayData = png
                    }
                } else if let img = UIImage(data: raw) {
                    webp = CoreBridge.imageToAnimatedWebP(img)
                    if trayData.isEmpty, let png = CoreBridge.makeTrayPNG(from: img) {
                        trayData = png
                    }
                } else {
                    webp = nil
                }
                if let webp {
                    stickers.append(IOSStickerItem(id: "moji_\(slug)", name: slug, emoji: "🦀", webpData: webp, sourceURL: f))
                }
            }
            if stickers.count >= 3 {
                packs.append(IOSStickerPack(
                    id: String(format: "clawd_%02d_clawdmoji", seq),
                    name: "ClawdMoji",
                    publisher: "afspies/ClawdMoji — MIT",
                    sourceName: "ClawdMoji",
                    trayPNG: trayData,
                    stickers: stickers
                ))
            }
        }

        return packs
    }
}
