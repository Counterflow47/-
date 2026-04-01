package TCP;

public class ServerThread extends Thread {
    public ServerThread() {
        setName("session-cleanup-thread");
        setDaemon(true);
    }

    @Override
    public void run() {
        while (true) {
            try {
                Server.removeExpiredSessions();
                Thread.sleep(5_000L);
            } catch (InterruptedException e) {
                interrupt();
                break;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }
}
