package com.armory.downloadmanager.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * One conversation with an AI service. Speaks the Claude Messages API, or the
 * OpenAI style chat API that Gemini and many other services offer.
 */
public final class AiClient {
    public static final class Tool {
        final String name;
        final String description;
        final String[] parameters;

        public Tool(String name, String description, String... parameters) {
            this.name = name;
            this.description = description;
            this.parameters = parameters;
        }
    }

    public static final class Call {
        public String id;
        public String name;
        public JSONObject input;
    }

    public static final class Result {
        final String id;
        final String text;
        final boolean error;

        public Result(String id, String text, boolean error) {
            this.id = id;
            this.text = text;
            this.error = error;
        }
    }

    public static final class Reply {
        public String text = "";
        public final List<Call> calls = new ArrayList<>();
    }

    private final boolean claude;
    private final String base;
    private final String key;
    private final String model;
    private JSONArray history = new JSONArray();
    private int historyChars;

    public AiClient(boolean claude, String base, String key, String model) {
        this.claude = claude;
        this.base = base.endsWith("/") ? base : base + "/";
        this.key = key;
        this.model = model;
    }

    /** Roughly how much conversation is being held and sent each time. */
    public int size() {
        return historyChars;
    }

    public int mark() {
        return history.length();
    }

    /** Forgets everything after a mark, so a failed turn leaves a valid history. */
    public void rollback(int mark) {
        JSONArray kept = new JSONArray();
        for (int i = 0; i < mark && i < history.length(); i++) kept.put(history.opt(i));
        history = kept;
        historyChars = history.toString().length();
    }

    private void remember(JSONObject message) {
        history.put(message);
        historyChars += message.toString().length();
    }

    public void addUser(String text) throws JSONException {
        remember(new JSONObject().put("role", "user").put("content", text));
    }

    public void addResults(List<Result> results) throws JSONException {
        if (claude) {
            JSONArray blocks = new JSONArray();
            for (Result r : results) {
                blocks.put(new JSONObject().put("type", "tool_result").put("tool_use_id", r.id)
                        .put("content", r.text).put("is_error", r.error));
            }
            remember(new JSONObject().put("role", "user").put("content", blocks));
        } else {
            for (Result r : results) {
                remember(new JSONObject().put("role", "tool").put("tool_call_id", r.id)
                        .put("content", r.text));
            }
        }
    }

    private static JSONObject schema(Tool tool) throws JSONException {
        JSONObject properties = new JSONObject();
        JSONArray required = new JSONArray();
        for (String p : tool.parameters) {
            properties.put(p, new JSONObject().put("type", "string"));
            required.put(p);
        }
        return new JSONObject().put("type", "object").put("properties", properties)
                .put("required", required);
    }

    public Reply next(String system, List<Tool> tools) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("model", model);
        JSONArray list = new JSONArray();
        for (Tool t : tools) {
            if (claude) {
                list.put(new JSONObject().put("name", t.name).put("description", t.description)
                        .put("input_schema", schema(t)));
            } else {
                list.put(new JSONObject().put("type", "function").put("function",
                        new JSONObject().put("name", t.name).put("description", t.description)
                                .put("parameters", schema(t))));
            }
        }
        body.put("tools", list);
        if (claude) {
            body.put("max_tokens", 8192).put("system", system).put("messages", history);
            return readClaude(call("messages", body));
        }
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", system));
        for (int i = 0; i < history.length(); i++) messages.put(history.get(i));
        body.put("messages", messages);
        return readChat(call("chat/completions", body));
    }

    private Reply readClaude(JSONObject response) throws IOException, JSONException {
        JSONArray content = response.getJSONArray("content");
        Reply reply = new Reply();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            String type = block.optString("type");
            if (type.equals("text")) {
                text.append(block.optString("text"));
            } else if (type.equals("tool_use")) {
                Call c = new Call();
                c.id = block.getString("id");
                c.name = block.getString("name");
                c.input = block.optJSONObject("input");
                if (c.input == null) c.input = new JSONObject();
                reply.calls.add(c);
            }
        }
        reply.text = text.toString().trim();
        if (content.length() == 0) {
            throw new IOException("refusal".equals(response.optString("stop_reason"))
                    ? "The assistant declined this request" : "The assistant sent an empty reply");
        }
        // Kept exactly as received, including any reasoning blocks.
        remember(new JSONObject().put("role", "assistant").put("content", content));
        return reply;
    }

    private Reply readChat(JSONObject response) throws IOException, JSONException {
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IOException("The assistant sent an empty reply");
        JSONObject message = choices.getJSONObject(0).getJSONObject("message");
        Reply reply = new Reply();
        if (!message.isNull("content")) reply.text = message.optString("content").trim();
        JSONArray calls = message.optJSONArray("tool_calls");
        for (int i = 0; calls != null && i < calls.length(); i++) {
            JSONObject item = calls.getJSONObject(i);
            if (item.optString("id").isEmpty()) item.put("id", "call_" + history.length() + "_" + i);
            JSONObject function = item.getJSONObject("function");
            Call c = new Call();
            c.id = item.getString("id");
            c.name = function.getString("name");
            try {
                c.input = new JSONObject(function.optString("arguments", "{}"));
            } catch (JSONException e) {
                c.input = new JSONObject();
            }
            reply.calls.add(c);
        }
        if (reply.calls.isEmpty() && reply.text.isEmpty()) {
            throw new IOException("The assistant sent an empty reply");
        }
        if (message.optString("role").isEmpty()) message.put("role", "assistant");
        // Kept exactly as received: some services require extra fields to come back.
        remember(message);
        return reply;
    }

    /** Model names the account can use. */
    public List<String> models() throws IOException, JSONException {
        JSONArray data = call("models", null).getJSONArray("data");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            String id = data.getJSONObject(i).optString("id");
            if (id.startsWith("models/")) id = id.substring(7);
            if (!id.isEmpty()) out.add(id);
        }
        return out;
    }

    private JSONObject call(String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            c.setInstanceFollowRedirects(false);      // the key goes only to this address
            c.setConnectTimeout(20000);
            c.setReadTimeout(120000);
            if (claude) {
                c.setRequestProperty("x-api-key", key);
                c.setRequestProperty("anthropic-version", "2023-06-01");
            } else {
                c.setRequestProperty("Authorization", "Bearer " + key);
            }
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int code = c.getResponseCode();
            String text = read(code < 400 ? c.getInputStream() : c.getErrorStream());
            if (code >= 200 && code < 300) return new JSONObject(text);
            throw new IOException(explain(code, text));
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > 4_000_000) throw new IOException("Reply too large");
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String explain(int code, String body) {
        String detail = "";
        try {
            String json = body.trim();
            JSONObject o = json.startsWith("[")
                    ? new JSONArray(json).getJSONObject(0) : new JSONObject(json);
            detail = o.getJSONObject("error").optString("message");
        } catch (JSONException ignored) {
            // the service did not send a readable reason
        }
        if (detail.length() > 300) detail = detail.substring(0, 300);
        String summary;
        if (code == 401 || code == 403) summary = "The API key was not accepted";
        else if (code == 404) summary = "Model or address not found. Check Setup";
        else if (code == 429) summary = "Rate or usage limit reached. Wait a little, or check your account";
        else summary = "The AI service returned error " + code;
        return detail.isEmpty() ? summary : summary + ": " + detail;
    }
}
