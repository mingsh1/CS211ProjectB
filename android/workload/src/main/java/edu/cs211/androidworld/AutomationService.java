package edu.cs211.androidworld;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AutomationService extends AccessibilityService {
    public static volatile AutomationService connected;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public static final class Observation {
        public final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        public final JSONArray elements = new JSONArray();
        public final Rect bounds = new Rect();
        public String signature() { return elements.toString(); }
    }

    @Override protected void onServiceConnected() { connected = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { RunnerService.cancelActive(); }
    @Override public void onDestroy() {
        if (connected == this) connected = null;
        RunnerService.cancelActive();
        super.onDestroy();
    }

    private <T> T main(Callable<T> callable) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        handler.post(task);
        try { return task.get(5, TimeUnit.SECONDS); }
        catch (ExecutionException error) {
            if (error.getCause() instanceof Exception) throw (Exception) error.getCause();
            throw error;
        }
        finally { task.cancel(false); }
    }

    public Observation observe() throws Exception {
        return main(() -> {
            // Markor updates/reuses file rows; ColorOS can retain their previous content descriptions.
            // Clear this service's node cache before reading a new decision snapshot.
            if (android.os.Build.VERSION.SDK_INT >= 33) clearCache();
            AccessibilityNodeInfo active = getRootInActiveWindow();
            String activePackage = active == null ? "" : String.valueOf(active.getPackageName());
            // During ColorOS window transitions the active-root cache can lag behind window focus.
            // Require a focused Markor application window; never select a background Markor window.
            if (!WorkloadSpec.PACKAGE.equals(activePackage)) {
                for (AccessibilityWindowInfo window : getWindows()) {
                    if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isFocused()) continue;
                    AccessibilityNodeInfo root = window.getRoot();
                    if (root != null && WorkloadSpec.PACKAGE.contentEquals(root.getPackageName())) {
                        active = root; activePackage = WorkloadSpec.PACKAGE; break;
                    }
                }
            }
            if (!WorkloadSpec.PACKAGE.equals(activePackage)) {
                throw new IllegalStateException("No focused accessible Markor window (active root: "
                        + (activePackage.isEmpty() ? "none" : activePackage) + "). No action executed.");
            }
            Observation result = new Observation();
            active.getBoundsInScreen(result.bounds);
            walk(active, result, new int[]{0}, 0);
            if (result.nodes.isEmpty()) throw new IllegalStateException("No accessible Markor controls.");
            return result;
        });
    }

    private void walk(AccessibilityNodeInfo node, Observation result, int[] visited, int depth) throws Exception {
        if (node == null || ++visited[0] > 700 || depth > 35 || result.nodes.size() >= 220) return;
        if (node.isVisibleToUser() && !node.isPassword()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            String text = node.getText() == null ? "" : node.getText().toString();
            String label = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
            if (!bounds.isEmpty() && (node.isClickable() || node.isEditable() || node.isScrollable()
                    || !text.isBlank() || !label.isBlank())) {
                int index = result.nodes.size();
                result.nodes.add(node);
                result.elements.put(new JSONObject().put("index", index)
                        .put("text", limit(text)).put("description", limit(label))
                        .put("resource_id", node.getViewIdResourceName()).put("class", String.valueOf(node.getClassName()))
                        .put("editable", node.isEditable()).put("clickable", node.isClickable())
                        .put("scrollable", node.isScrollable()).put("enabled", node.isEnabled())
                        .put("bounds", new JSONArray().put(bounds.left).put(bounds.top).put(bounds.right).put(bounds.bottom)));
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) walk(node.getChild(i), result, visited, depth + 1);
    }

    private static String limit(String text) { return text.substring(0, Math.min(text.length(), 500)); }

    public void execute(AgentAction action, Observation original, AtomicBoolean cancelled) throws Exception {
        if (cancelled.get()) throw new InterruptedException();
        if (action.type.equals("wait")) { Thread.sleep(1000); return; }
        if (!observe().signature().equals(original.signature())) throw new IllegalStateException("UI changed during inference; refreshing observation.");
        if (action.type.equals("status")) return;
        CountDownLatch finished = new CountDownLatch(1);
        AtomicBoolean successful = new AtomicBoolean();
        long actionDeadline = android.os.SystemClock.uptimeMillis() + 4500;
        main(() -> {
            if (cancelled.get()) return null;
            boolean focusedMarkor = false;
            for (AccessibilityWindowInfo window : getWindows()) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused()) {
                    AccessibilityNodeInfo root = window.getRoot();
                    if (root != null && WorkloadSpec.PACKAGE.contentEquals(root.getPackageName())) focusedMarkor = true;
                }
            }
            if (!focusedMarkor) { finished.countDown(); return null; }
            if (cancelled.get() || android.os.SystemClock.uptimeMillis() > actionDeadline) {
                finished.countDown(); return null;
            }
            if (action.type.equals("navigate_back")) {
                successful.set(performGlobalAction(GLOBAL_ACTION_BACK));
                finished.countDown();
            } else if (action.type.equals("input_text")) {
                AccessibilityNodeInfo node = original.nodes.get(action.index);
                if (node.refresh() && node.isEditable() && node.isEnabled()) {
                    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    Bundle arguments = new Bundle();
                    arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text);
                    if (!cancelled.get() && android.os.SystemClock.uptimeMillis() <= actionDeadline) {
                        successful.set(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments));
                    }
                }
                finished.countDown();
            } else {
                Path path = new Path();
                long duration = 100;
                if (action.type.equals("scroll")) {
                    Rect b = original.bounds;
                    float x = b.centerX(), y = b.centerY();
                    switch (action.direction) {
                        case "down": path.moveTo(x, b.top + b.height() * .75f); path.lineTo(x, b.top + b.height() * .3f); break;
                        case "up": path.moveTo(x, b.top + b.height() * .3f); path.lineTo(x, b.top + b.height() * .75f); break;
                        case "right": path.moveTo(b.left + b.width() * .75f, y); path.lineTo(b.left + b.width() * .3f, y); break;
                        case "left": path.moveTo(b.left + b.width() * .3f, y); path.lineTo(b.left + b.width() * .75f, y); break;
                    }
                    duration = 450;
                } else {
                    AccessibilityNodeInfo node = original.nodes.get(action.index);
                    if (!node.refresh() || !node.isVisibleToUser() || !node.isEnabled()) { finished.countDown(); return null; }
                    Rect b = new Rect(); node.getBoundsInScreen(b);
                    if (b.isEmpty() || !original.bounds.contains(b.centerX(), b.centerY())) { finished.countDown(); return null; }
                    path.moveTo(b.centerX(), b.centerY());
                    duration = action.type.equals("long_press") ? 900 : 100;
                }
                if (cancelled.get() || android.os.SystemClock.uptimeMillis() > actionDeadline) {
                    finished.countDown(); return null;
                }
                boolean accepted = dispatchGesture(new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build(), new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gesture) { successful.set(true); finished.countDown(); }
                    @Override public void onCancelled(GestureDescription gesture) { finished.countDown(); }
                }, handler);
                if (!accepted) finished.countDown();
            }
            return null;
        });
        if (!finished.await(4, TimeUnit.SECONDS) || !successful.get()) throw new IllegalStateException("Android did not complete the requested action.");
        if (cancelled.get()) throw new InterruptedException();
    }
}
