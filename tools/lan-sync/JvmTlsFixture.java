import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HexFormat;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509TrustManager;

/** Standalone JDK 17+ fixture. Only loopback, with two pre-provisioned test certificates. */
class JvmTlsFixture {
    public static void main(String[] args) throws Exception {
        if (!(args.length == 2 && args[0].equals("pin")) && !(args.length == 3 || (args.length == 4 && (args[3].equals("oversized") || args[3].equals("idle") || args[3].equals("progress")))))
            throw new IllegalArgumentException("Use: pin <fixture.p12> or <fixture.p12> <peer-pin> <loopback-port> [oversized|idle|progress]");
        char[] password = "testfixture".toCharArray();
        KeyStore identity = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(Path.of(args[args.length == 2 ? 1 : 0]))) {
            identity.load(in, password);
        }
        if (args.length == 2) {
            System.out.println(HexFormat.of().formatHex(fingerprint((X509Certificate) identity.getCertificate("peer"))));
            return;
        }
        byte[] expected = HexFormat.of().parseHex(args[1]);
        if (expected.length != 32) throw new IllegalArgumentException("Invalid SHA-256 pin");
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(identity, password);
        var trust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Client role is not supported by the fixture");
            }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing server identity");
                chain[0].checkValidity();
                if (!MessageDigest.isEqual(expected, fingerprint(chain[0])))
                    throw new CertificateException("Wrong server identity");
            }
        };
        var tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), new X509TrustManager[] { trust }, null);
        var address = InetAddress.getByName("127.0.0.1");
        int port = Integer.parseInt(args[2]);
        try (Socket tcp = new Socket(address, port);
             SSLSocket socket = (SSLSocket) tls.getSocketFactory().createSocket(tcp, "127.0.0.1", port, true)) {
            socket.setSoTimeout(5000);
            socket.setEnabledProtocols(new String[] { "TLSv1.3" });
            socket.startHandshake();
            if (socket.getSession().getLocalCertificates() == null)
                throw new IllegalStateException("Missing JVM client identity");
            if (args.length == 4 && args[3].equals("idle")) {
                socket.setSoTimeout(16000);
                if (socket.getInputStream().read() != -1)
                    throw new IllegalStateException("Idle fixture received unexpected data");
                System.out.println("TLSv1.3: idle socket closed");
                return;
            }
            var out = new DataOutputStream(socket.getOutputStream());
            if (args.length == 4 && args[3].equals("oversized")) {
                out.writeInt(512 * 1024 + 1);
                out.flush();
                if (socket.getInputStream().read() != -1)
                    throw new IllegalStateException("Oversized frame was not rejected");
                System.out.println("TLSv1.3: oversized frame rejected");
                return;
            }
            var in = new DataInputStream(socket.getInputStream());
            if (args.length == 4 && args[3].equals("progress")) {
                byte[] ready = { 0x4b, 0x4c, 0x50, 0x44, 1 };
                if (in.readInt() != ready.length || !Arrays.equals(in.readNBytes(ready.length), ready))
                    throw new IllegalStateException("Invalid readiness response");
                out.writeInt(ready.length);
                out.write(ready);
            }
            out.writeInt(3);
            out.write(new byte[] { 1, 2, 3 });
            out.writeInt(0);
            out.flush();
            if (in.readInt() != 3 || !Arrays.equals(in.readNBytes(3), new byte[] { 4, 5, 6 }) || in.readInt() != 0)
                throw new IllegalStateException("Unexpected framed response");
            System.out.println(socket.getSession().getProtocol() + ": synthetic framed bytes passed in both directions");
        }
    }

    private static byte[] fingerprint(X509Certificate leaf) throws CertificateException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
