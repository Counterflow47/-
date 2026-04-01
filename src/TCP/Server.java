package TCP;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public class Server {
    public static final int PORT = 9999;
    private static final long SESSION_TIMEOUT_MS = 90_000L;
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    private static final Map<String, UserSession> SESSIONS = new ConcurrentHashMap<>();
    private static final Map<String, String> USERNAME_TO_TOKEN = new ConcurrentHashMap<>();
    private static final List<ChatMessage> MESSAGES = Collections.synchronizedList(new ArrayList<>());
    private static final AtomicLong MESSAGE_ID = new AtomicLong(0L);

    private static final Path WEB_ROOT = Paths.get("web").toAbsolutePath().normalize();

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/", new StaticFileHandler("index.html", "text/html; charset=utf-8"));
        server.createContext("/style.css", new StaticFileHandler("style.css", "text/css; charset=utf-8"));
        server.createContext("/app.js", new StaticFileHandler("app.js", "application/javascript; charset=utf-8"));

        server.createContext("/api/session", new SessionHandler());
        server.createContext("/api/register", new RegisterHandler());
        server.createContext("/api/send", new SendHandler());
        server.createContext("/api/messages", new MessagesHandler());
        server.createContext("/api/logout", new LogoutHandler());

        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        addSystemMessage("聊天室已启动，欢迎进入公共聊天室。");
        new ServerThread().start();

        System.out.println("========================================");
        System.out.println("聊天室服务已启动");
        System.out.println("请在浏览器打开: http://localhost:" + PORT);
        System.out.println("网页静态资源目录: " + WEB_ROOT);
        System.out.println("========================================");
    }

    public static void removeExpiredSessions() {
        long now = System.currentTimeMillis();
        List<String> expiredTokens = new ArrayList<>();

        for (Map.Entry<String, UserSession> entry : SESSIONS.entrySet()) {
            if (now - entry.getValue().lastActiveAt > SESSION_TIMEOUT_MS) {
                expiredTokens.add(entry.getKey());
            }
        }

        for (String token : expiredTokens) {
            logoutByToken(token, true);
        }
    }

    private static void touchSession(String token) {
        UserSession session = SESSIONS.get(token);
        if (session != null) {
            session.lastActiveAt = System.currentTimeMillis();
        }
    }

    private static synchronized boolean usernameExists(String username) {
        return USERNAME_TO_TOKEN.containsKey(username.toLowerCase());
    }

    private static synchronized String registerUser(String username) {
        String normalized = username.trim();
        String token = UUID.randomUUID().toString();
        UserSession session = new UserSession(token, normalized);
        SESSIONS.put(token, session);
        USERNAME_TO_TOKEN.put(normalized.toLowerCase(), token);
        addSystemMessage(normalized + " 加入了聊天室");
        return token;
    }

    private static synchronized void logoutByToken(String token, boolean silentOnMissing) {
        UserSession removed = SESSIONS.remove(token);
        if (removed == null) {
            if (!silentOnMissing) {
                throw new IllegalArgumentException("用户不存在或已经退出");
            }
            return;
        }
        USERNAME_TO_TOKEN.remove(removed.username.toLowerCase());
        addSystemMessage(removed.username + " 离开了聊天室");
    }

    private static void addSystemMessage(String content) {
        addMessage("system", "系统", content);
    }

    private static void addChatMessage(String username, String content) {
        addMessage("chat", username, content);
    }

    private static void addMessage(String type, String username, String content) {
        long id = MESSAGE_ID.incrementAndGet();
        String time = LocalDateTime.now().format(TIME_FORMATTER);
        ChatMessage message = new ChatMessage(id, type, username, content, time);
        MESSAGES.add(message);
        System.out.printf("[%s] %s: %s%n", time, username, content);
    }

    private static String getRequestBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseFormEncoded(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        String[] pairs = raw.split("&");
        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }
            String[] kv = pair.split("=", 2);
            String key = urlDecode(kv[0]);
            String value = kv.length > 1 ? urlDecode(kv[1]) : "";
            result.put(key, value);
        }
        return result;
    }

    private static Map<String, String> parseQuery(String query) {
        return parseFormEncoded(query);
    }

    private static String urlDecode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static boolean isValidUsername(String username) {
        if (username == null) {
            return false;
        }
        String trimmed = username.trim();
        if (trimmed.length() < 2 || trimmed.length() > 16) {
            return false;
        }
        for (char c : trimmed.toCharArray()) {
            boolean ok = Character.isLetterOrDigit(c) || c == '_' || c == '-' || Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static void sendJson(HttpExchange exchange, int statusCode, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "application/json; charset=utf-8");
        headers.set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendText(HttpExchange exchange, int statusCode, String contentType, byte[] bytes) throws IOException {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String buildMessagesResponse(long sinceId) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"success\":true,\"messages\":[");

        boolean first = true;
        synchronized (MESSAGES) {
            for (ChatMessage message : MESSAGES) {
                if (message.id > sinceId) {
                    if (!first) {
                        sb.append(',');
                    }
                    sb.append(message.toJson());
                    first = false;
                }
            }
        }

        sb.append("],\"users\":[");
        List<String> users = new ArrayList<>();
        for (UserSession session : SESSIONS.values()) {
            users.add(session.username);
        }
        users.sort(Comparator.naturalOrder());
        for (int i = 0; i < users.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(jsonEscape(users.get(i))).append('"');
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String jsonEscape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (char c : value.toCharArray()) {
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static class StaticFileHandler implements HttpHandler {
        private final String fileName;
        private final String contentType;

        StaticFileHandler(String fileName, String contentType) {
            this.fileName = fileName;
            this.contentType = contentType;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }
            Path file = WEB_ROOT.resolve(fileName).normalize();
            if (!file.startsWith(WEB_ROOT) || !Files.exists(file)) {
                sendJson(exchange, 404, "{\"success\":false,\"message\":\"资源不存在\"}");
                return;
            }
            sendText(exchange, 200, contentType, Files.readAllBytes(file));
        }
    }

    private static class SessionHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }
            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            String token = query.getOrDefault("token", "").trim();
            UserSession session = SESSIONS.get(token);
            if (session == null) {
                sendJson(exchange, 200, "{\"success\":false,\"message\":\"会话已失效\"}");
                return;
            }
            touchSession(token);
            String json = "{\"success\":true,\"username\":\"" + jsonEscape(session.username) + "\"}";
            sendJson(exchange, 200, json);
        }
    }

    private static class RegisterHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }

            Map<String, String> form = parseFormEncoded(getRequestBody(exchange));
            String username = form.getOrDefault("username", "").trim();

            if (!isValidUsername(username)) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"昵称必须为2-16位，只能包含中文、字母、数字、_、-\"}");
                return;
            }

            if (usernameExists(username)) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"该昵称已被占用，请换一个\"}");
                return;
            }

            String token = registerUser(username);
            String json = "{\"success\":true,\"token\":\"" + jsonEscape(token)
                    + "\",\"username\":\"" + jsonEscape(username) + "\"}";
            sendJson(exchange, 200, json);
        }
    }

    private static class SendHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }

            Map<String, String> form = parseFormEncoded(getRequestBody(exchange));
            String token = form.getOrDefault("token", "").trim();
            String content = form.getOrDefault("content", "").trim();
            UserSession session = SESSIONS.get(token);

            if (session == null) {
                sendJson(exchange, 401, "{\"success\":false,\"message\":\"请先注册昵称\"}");
                return;
            }
            if (content.isEmpty()) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"消息不能为空\"}");
                return;
            }
            if (content.length() > 300) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"单条消息不能超过300个字符\"}");
                return;
            }

            touchSession(token);
            addChatMessage(session.username, content);
            sendJson(exchange, 200, "{\"success\":true}");
        }
    }

    private static class MessagesHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }

            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            String token = query.getOrDefault("token", "").trim();
            String sinceValue = query.getOrDefault("since", "0").trim();
            long sinceId = 0L;
            try {
                sinceId = Long.parseLong(sinceValue);
            } catch (NumberFormatException ignored) {
            }

            UserSession session = SESSIONS.get(token);
            if (session == null) {
                sendJson(exchange, 401, "{\"success\":false,\"message\":\"会话已失效，请重新进入聊天室\"}");
                return;
            }

            touchSession(token);
            sendJson(exchange, 200, buildMessagesResponse(sinceId));
        }
    }

    private static class LogoutHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method Not Allowed\"}");
                return;
            }
            Map<String, String> form = parseFormEncoded(getRequestBody(exchange));
            String token = form.getOrDefault("token", "").trim();
            try {
                logoutByToken(token, false);
                sendJson(exchange, 200, "{\"success\":true}");
            } catch (IllegalArgumentException e) {
                sendJson(exchange, 200, "{\"success\":false,\"message\":\"" + jsonEscape(e.getMessage()) + "\"}");
            }
        }
    }

    private static class UserSession {
        private final String token;
        private final String username;
        private volatile long lastActiveAt;

        private UserSession(String token, String username) {
            this.token = token;
            this.username = username;
            this.lastActiveAt = System.currentTimeMillis();
        }
    }

    private static class ChatMessage {
        private final long id;
        private final String type;
        private final String username;
        private final String content;
        private final String time;

        private ChatMessage(long id, String type, String username, String content, String time) {
            this.id = id;
            this.type = type;
            this.username = username;
            this.content = content;
            this.time = time;
        }

        private String toJson() {
            return "{"
                    + "\"id\":" + id + ","
                    + "\"type\":\"" + jsonEscape(type) + "\"," 
                    + "\"username\":\"" + jsonEscape(username) + "\"," 
                    + "\"content\":\"" + jsonEscape(content) + "\"," 
                    + "\"time\":\"" + jsonEscape(time) + "\""
                    + "}";
        }
    }
}
