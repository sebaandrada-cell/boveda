// ImageUtil.swift — normaliza una foto (de cámara o galería) antes de cifrarla y subirla.
//
// Reescala a un lado máximo (2048px por defecto) y recomprime a JPEG. La orientación se
// resuelve sola: UIImage conoce su orientación y `draw(in:)` la dibuja derecha, así que el
// JPEG resultante ya queda bien sin tocar el EXIF (equivalente a la corrección que hace Android).

import UIKit

enum ImageUtil {
    static func normalizeJPEG(_ data: Data, maxDim: CGFloat = 2048, quality: CGFloat = 0.85) -> Data {
        guard let img = UIImage(data: data) else { return data }
        let w = img.size.width, h = img.size.height
        guard w > 0, h > 0 else { return data }

        let scale = min(1, maxDim / max(w, h))                // nunca agranda
        let target = CGSize(width: w * scale, height: h * scale)

        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1                                       // píxeles 1:1, sin densidad de pantalla
        format.opaque = true
        let resized = UIGraphicsImageRenderer(size: target, format: format).image { _ in
            img.draw(in: CGRect(origin: .zero, size: target)) // dibuja con orientación corregida
        }
        return resized.jpegData(compressionQuality: quality) ?? data
    }
}
