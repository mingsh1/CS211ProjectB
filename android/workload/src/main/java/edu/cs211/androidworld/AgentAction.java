package edu.cs211.androidworld;

import org.json.JSONObject;
import org.json.JSONTokener;

/** Explicit allowlist: model output is never interpreted as shell commands or intents. */
public final class AgentAction {
    public final String type, text, direction, status;
    public final int index;
    public final JSONObject json;
    public AgentAction(String raw, int elementCount) throws Exception {
        JSONTokener tokens = new JSONTokener(raw);
        Object parsed = tokens.nextValue();
        if (!(parsed instanceof JSONObject) || tokens.nextClean() != 0) {
            throw new IllegalArgumentException("Expected exactly one JSON action object.");
        }
        json = (JSONObject) parsed;
        type = json.getString("action_type");
        text = json.optString("text", "");
        direction = json.optString("direction", "down");
        status = json.optString("goal_status", "");
        Object value = json.opt("index");
        if (value != null && value != JSONObject.NULL && (!(value instanceof Number)
                || ((Number) value).doubleValue() != ((Number) value).intValue())) {
            throw new IllegalArgumentException("Element index must be an integer.");
        }
        index = json.optInt("index", -1);
        switch (type) {
            case "click": case "long_press": case "input_text":
                if (index < 0 || index >= elementCount) throw new IllegalArgumentException("Element index is out of range.");
                if (type.equals("input_text") && (text.length() > 5000 || !json.has("text"))) {
                    throw new IllegalArgumentException("Invalid input text.");
                }
                break;
            case "scroll":
                if (!java.util.Set.of("up", "down", "left", "right").contains(direction)) {
                    throw new IllegalArgumentException("Invalid scroll direction.");
                }
                break;
            case "navigate_back": case "wait": break;
            case "status":
                if (!java.util.Set.of("complete", "infeasible").contains(status)) {
                    throw new IllegalArgumentException("Invalid completion status.");
                }
                break;
            default: throw new IllegalArgumentException("Unsupported action type.");
        }
    }
}
