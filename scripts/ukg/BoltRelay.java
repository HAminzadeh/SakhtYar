import java.io.IOException;
import java.net.*;
import java.util.concurrent.Semaphore;

/** Fixed-destination, bounded TCP relay. TLS/authentication remain end-to-end. */
public final class BoltRelay {
    private static final Semaphore SLOTS = new Semaphore(16);
    private static final int TIMEOUT = 120_000;
    private static void pipe(Socket from, Socket to) {
        try {
            byte[] buf = new byte[16384];
            int n;
            var in = from.getInputStream();
            var out = to.getOutputStream();
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            to.shutdownOutput();
        } catch (IOException e) {
            try { from.close(); } catch (IOException ignored) {}
            try { to.close(); } catch (IOException ignored) {}
        }
    }
    private static void relay(Socket client) {
        try (client; Socket target = new Socket()) {
            target.connect(new InetSocketAddress("knowledge-graph", 7687), 5000);
            target.setSoTimeout(TIMEOUT);
            client.setSoTimeout(TIMEOUT);
            Thread back = new Thread(() -> pipe(target, client), "bolt-return");
            back.start();
            pipe(client, target);
            back.join();
        } catch (IOException e) {
            // No payload, destination credentials or TLS material logged.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally { SLOTS.release(); }
    }
    public static void main(String[] args) throws IOException {
        if (args.length != 0) throw new IllegalArgumentException("No runtime arguments permitted");
        try (ServerSocket listener = new ServerSocket()) {
            listener.bind(new InetSocketAddress("0.0.0.0", 7687), 32);
            while (true) {
                Socket client = listener.accept();
                if (!SLOTS.tryAcquire()) { client.close(); continue; }
                new Thread(() -> relay(client), "bolt-forward").start();
            }
        }
    }
}
