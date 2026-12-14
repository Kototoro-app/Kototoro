import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.skepsun.kototoro.desktop.app.DesktopDriveCredentialStoreKt;
import org.skepsun.kototoro.desktop.app.DesktopLanIdentity;

// Exercise the real OS credential backend, using an explicitly named throwaway profile.
class DesktopLanIdentityFixture {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected <fixture dir> <create|reopen|clear>");
        var root = Path.of(args[0]).toRealPath();
        if (!root.getFileName().toString().startsWith("kototoro-lan-keyring-fixture-")) {
            throw new IllegalArgumentException("Use a new temporary kototoro-lan-keyring-fixture-* directory");
        }
        var phase = args[1];
        var profile = root.resolve("isolated-profile");
        var fingerprint = root.resolve("fixture-fingerprint.txt");
        var slot = DesktopDriveCredentialStoreKt.desktopLanCredentialStore(profile);
        if ("clear".equals(phase)) {
            slot.clear();
            if (slot.read() != null) throw new IllegalStateException("Fixture slot was not cleared");
        } else {
            if ("create".equals(phase)) {
                if (Files.exists(fingerprint) || slot.read() != null)
                    throw new IllegalStateException("Fixture slot must start empty");
            } else if (!"reopen".equals(phase) || !Files.isRegularFile(fingerprint) || slot.read() == null) {
                throw new IllegalStateException("Reopen requires an existing identity and fingerprint");
            }

            String pin = DesktopLanIdentity.INSTANCE.open(profile, slot, (keys, password, peers) -> {
                try {
                    var leaf = keys.getCertificate(keys.aliases().nextElement());
                    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded()));
                } catch (Exception e) { throw new IllegalStateException(e); }
            });
            if ("create".equals(phase)) Files.writeString(fingerprint, pin, StandardOpenOption.CREATE_NEW);
            else if (!Files.readString(fingerprint).equals(pin)) throw new IllegalStateException("Identity changed");
            if (slot.read() == null) throw new IllegalStateException("Identity is missing from the system credential store");
            try (var files = Files.walk(profile)) {
                var expected = profile.resolve("lan-sync/identity.lock");
                if (!files.filter(Files::isRegularFile).toList().equals(java.util.List.of(expected)) || Files.size(expected) != 0)
                    throw new IllegalStateException("Unexpected credential material in app profile");
            }
        }
        System.out.println("PASS desktop OS keyring: " + phase);
    }
}
