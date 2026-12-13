import java.nio.file.Path;
import org.skepsun.kototoro.desktop.app.DesktopLanNative;

// Run with a temporary copy of the distribution's resource layout; uses no profile or network.
class DesktopBundledLanLoadFixture {
    public static void main(String[] args) {
        if (args.length != 1) throw new IllegalArgumentException("Expected <resources-directory>");
        var resources = Path.of(args[0]).toAbsolutePath().normalize();
        var nativeComponent = DesktopLanNative.Companion.installed(resources.toString(), false);
        if (!nativeComponent.available()) throw new IllegalStateException("Bundled LAN pairing unavailable");
        nativeComponent.load();
        System.out.println("PASS: loaded verified bundled LAN pairing without developer mode");
    }
}
