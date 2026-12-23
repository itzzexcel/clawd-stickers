import Foundation
import UIKit

/// Swift wrapper over the shared C++20 clawd-core C ABI (libwebp WebPAnimEncoder + zlib gzip).
enum CoreBridge {

    static var version: String {
        guard let cStr = clawd_version() else { return "clawd-core" }
        return String(cString: cStr)
    }

    static func gifToAnimatedWebP(_ gifData: Data) -> Data? {
        var out = ClawdBuffer(data: nil, size: 0)
        let rc = gifData.withUnsafeBytes { raw -> Int32 in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return -1 }
            return clawd_gif_to_webp(ptr, raw.count, &out)
        }
        guard rc == 0, let outPtr = out.data else { return nil }
        defer { clawd_free(&out) }
        return Data(bytes: outPtr, count: out.size)
    }

    static func gifToTGS(_ gifData: Data) -> Data? {
        var out = ClawdBuffer(data: nil, size: 0)
        let rc = gifData.withUnsafeBytes { raw -> Int32 in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return -1 }
            return clawd_gif_to_tgs(ptr, raw.count, &out)
        }
        guard rc == 0, let outPtr = out.data else { return nil }
        defer { clawd_free(&out) }
        return Data(bytes: outPtr, count: out.size)
    }

    static func imageToAnimatedWebP(_ image: UIImage) -> Data? {
        guard let rgba = rgbaBytes(from: image) else { return nil }
        var out = ClawdBuffer(data: nil, size: 0)
        let rc = rgba.bytes.withUnsafeBytes { raw -> Int32 in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return -1 }
            return clawd_rgba_to_webp(ptr, Int32(rgba.width), Int32(rgba.height), &out)
        }
        guard rc == 0, let outPtr = out.data else { return nil }
        defer { clawd_free(&out) }
        return Data(bytes: outPtr, count: out.size)
    }

    static func imageToTGS(_ image: UIImage) -> Data? {
        guard let rgba = rgbaBytes(from: image) else { return nil }
        var out = ClawdBuffer(data: nil, size: 0)
        let rc = rgba.bytes.withUnsafeBytes { raw -> Int32 in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return -1 }
            return clawd_rgba_to_tgs(ptr, Int32(rgba.width), Int32(rgba.height), &out)
        }
        guard rc == 0, let outPtr = out.data else { return nil }
        defer { clawd_free(&out) }
        return Data(bytes: outPtr, count: out.size)
    }

    static func gifBestFrameImage(_ gifData: Data) -> UIImage? {
        var out = ClawdBuffer(data: nil, size: 0)
        var w: Int32 = 0
        var h: Int32 = 0
        let rc = gifData.withUnsafeBytes { raw -> Int32 in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return -1 }
            return clawd_gif_best_frame_rgba(ptr, raw.count, &w, &h, &out)
        }
        guard rc == 0, let outPtr = out.data, w > 0, h > 0 else { return nil }
        defer { clawd_free(&out) }
        let data = Data(bytes: outPtr, count: out.size)
        return imageFromRGBA(data, width: Int(w), height: Int(h))
    }

    static func makeTrayPNG(from image: UIImage) -> Data? {
        let size = CGSize(width: 96, height: 96)
        let renderer = UIGraphicsImageRenderer(size: size)
        let rendered = renderer.image { _ in
            let rect = CGRect(x: 8, y: 8, width: 80, height: 80)
            image.draw(in: rect)
        }
        return rendered.pngData()
    }

    private static func rgbaBytes(from image: UIImage) -> (bytes: Data, width: Int, height: Int)? {
        guard let cg = image.cgImage else { return nil }
        let w = cg.width
        let h = cg.height
        var data = Data(count: w * h * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let ok = data.withUnsafeMutableBytes { raw -> Bool in
            guard let ctx = CGContext(
                data: raw.baseAddress,
                width: w,
                height: h,
                bitsPerComponent: 8,
                bytesPerRow: w * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        return ok ? (data, w, h) : nil
    }

    private static func imageFromRGBA(_ data: Data, width: Int, height: Int) -> UIImage? {
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let provider = CGDataProvider(data: data as CFData),
              let cg = CGImage(
                width: width,
                height: height,
                bitsPerComponent: 8,
                bitsPerPixel: 32,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.last.rawValue),
                provider: provider,
                decode: nil,
                shouldInterpolate: false,
                intent: .defaultIntent
              ) else { return nil }
        return UIImage(cgImage: cg)
    }
}
