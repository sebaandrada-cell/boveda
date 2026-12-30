// ImageUtil.swift — Prepara las fotos antes de cifrarlas y las abre reducidas al enseñarlas.
//
// ImageIO reduce al leer, sin cargar entera una foto enorme, y aplica la orientación. Al recomprimir se pierden los
// metadatos (lugar, cámara, fecha): a la nube solo van los píxeles, y cifrados.

import UIKit
import ImageIO

enum ImageUtil {
    /// JPEG de 2048 píxeles como mucho, sin metadatos; nil si no es una imagen que se pueda abrir.
    static func normalizeJPEG(_ data: Data) -> Data? {
        reduced(data, longSide: 2048)?.jpegData(compressionQuality: 0.85)
    }

    /// Miniatura de una foto ya normalizada; nil si no se puede hacer (la foto se sube igual, sin ella).
    static func thumbnail(_ jpeg: Data) -> Data? {
        guard let small = grid(jpeg) else { return nil }
        return [0.8, 0.55].lazy.compactMap { small.jpegData(compressionQuality: $0) }.first { $0.count <= Thumb.maxBytes }
    }

    /// Tamaño de un cuadro de la cuadrícula.
    static func grid(_ data: Data) -> UIImage? {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil),
              let p = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
              let w = p[kCGImagePropertyPixelWidth] as? Double, let h = p[kCGImagePropertyPixelHeight] as? Double, w > 0, h > 0 else { return nil }
        return reduced(data, longSide: Thumb.longSide(width: w, height: h))
    }

    private static func reduced(_ data: Data, longSide: Double) -> UIImage? {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let opts: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                                     kCGImageSourceShouldCacheImmediately: true, kCGImageSourceThumbnailMaxPixelSize: longSide]
        return CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary).map { UIImage(cgImage: $0) }
    }
}
