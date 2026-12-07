package edu.cs211.androidworld;

import org.json.*;

/** Extracts only fixed quota categories and a bounded retry delay; never returns provider text. */
final class GeminiFailure {
    boolean dailyQuota;
    boolean minuteQuota;
    long retryMillis;

    static GeminiFailure parse(String body) {
        GeminiFailure result = new GeminiFailure();
        try {
            JSONArray details = new JSONObject(body).getJSONObject("error").optJSONArray("details");
            if (details == null) return result;
            for (int i = 0; i < details.length(); i++) {
                JSONObject detail = details.getJSONObject(i);
                String type = detail.optString("@type");
                if (type.endsWith("/google.rpc.RetryInfo")) {
                    String delay = detail.optString("retryDelay");
                    if (delay.matches("[0-9]{1,6}(\\.[0-9]{1,9})?s")) {
                        result.retryMillis = Math.min(60000, Math.max(1000,
                                (long) Math.ceil(Double.parseDouble(delay.substring(0, delay.length() - 1)) * 1000)));
                    }
                } else if (type.endsWith("/google.rpc.QuotaFailure")) {
                    JSONArray violations = detail.optJSONArray("violations");
                    if (violations != null) for (int n = 0; n < violations.length(); n++) {
                        String quota = violations.getJSONObject(n).optString("quotaId");
                        result.dailyQuota |= quota.contains("PerDay");
                        result.minuteQuota |= quota.contains("PerMinute");
                    }
                }
            }
        } catch (Exception ignored) { /* Unrecognized provider bodies stay private and unclassified. */ }
        return result;
    }

    String category() { return dailyQuota ? "daily_quota" : minuteQuota ? "minute_quota" : "unspecified_quota"; }
}
