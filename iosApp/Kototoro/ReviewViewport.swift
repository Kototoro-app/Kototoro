import Foundation

enum ReviewViewport {
    /// Inverse of scaleAspectFit and SourceImageFile.splitPage, in the unsplit renderer's points.
    static func imageRect(size: CGSize, scale: CGFloat, segment: Int, bounds: CGRect, visible: CGRect) -> CGRect? {
        guard size.width > 0, size.height > 0, scale > 0, !bounds.isEmpty, !visible.isEmpty,
              (0...2).contains(segment) else { return nil }
        let width = segment == 0 ? size.width : floor(size.width * scale / 2) / scale
        guard width > 0 else { return nil }
        let fit = min(bounds.width / width, bounds.height / size.height)
        let frame = CGRect(x: bounds.midX - width * fit / 2, y: bounds.midY - size.height * fit / 2,
                           width: width * fit, height: size.height * fit)
        let clip = visible.intersection(frame)
        guard !clip.isEmpty else { return nil }
        let origin = segment == 2 ? size.width - width : 0
        return CGRect(x: origin + (clip.minX - frame.minX) / fit, y: (clip.minY - frame.minY) / fit,
                      width: clip.width / fit, height: clip.height / fit)
    }
}
