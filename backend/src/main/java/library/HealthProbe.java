package library;

import java.net.HttpURLConnection;
import java.net.URI;

final class HealthProbe {
    public static void main(String[] args) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)
                URI.create("http://127.0.0.1:8080/api/health").toURL().openConnection();
        try {
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(3000);
            if (connection.getResponseCode() != 200) {
                throw new IllegalStateException("Database readiness request failed");
            }
        } finally {
            connection.disconnect();
        }
    }
}
