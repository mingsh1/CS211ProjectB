package edu.cs211.androidworld;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Bounded SSE decoder. Only final answer text is retained; thought parts are ignored. */
final class GeminiSse {
    static JSONObject read(InputStream input) throws Exception {
        InputStream bounded = new FilterInputStream(input) {
            int remaining = 2 * 1024 * 1024;
            @Override public int read() throws IOException {
                int value = super.read();
                if (value >= 0 && --remaining < 0) throw new IOException("Model stream exceeds size limit.");
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = in.read(bytes, offset, length);
                if (count > 0 && (remaining -= count) < 0) throw new IOException("Model stream exceeds size limit.");
                return count;
            }
        };
        StringBuilder text = new StringBuilder(), frame = new StringBuilder();
        JSONObject metadata = new JSONObject();
        String reason = "";
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(bounded, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (frame.length() > 0) {
                        reason = consume(frame.toString(), text, reason, metadata); frame.setLength(0);
                        if (!reason.isEmpty()) break;
                    }
                } else if (line.startsWith("data:")) {
                    if (frame.length() > 0) frame.append('\n');
                    frame.append(line.substring(5).trim());
                }
            }
            if (frame.length() > 0 && reason.isEmpty()) reason = consume(frame.toString(), text, reason, metadata);
        }
        if (text.length() > 12000) throw new IOException("Model action exceeds size limit.");
        return metadata.put("candidates", new JSONArray().put(new JSONObject().put("finishReason", reason)
                .put("content", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text.toString()))))));
    }
    private static String consume(String frame, StringBuilder text, String reason, JSONObject metadata) throws Exception {
        if (frame.equals("[DONE]")) return reason;
        JSONObject event = new JSONObject(frame);
        for (String key : java.util.List.of("modelVersion", "usageMetadata", "responseId")) {
            if (event.has(key)) metadata.put(key, event.get(key));
        }
        if (event.has("error")) throw new IOException("Provider returned a streaming error.");
        JSONArray candidates = event.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return reason;
        JSONObject candidate = candidates.getJSONObject(0);
        JSONObject content = candidate.optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts != null) for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (!part.optBoolean("thought", false)) text.append(part.optString("text", ""));
        }
        if (text.length() > 12000) throw new IOException("Model action exceeds size limit.");
        return candidate.optString("finishReason", reason);
    }
}
