package edu.cs211.androidworld;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** Rootless adaptation of AndroidWorld's Markor task semantics. No Android dependencies. */
public final class WorkloadSpec {
    public static final String PACKAGE = "net.gsantner.markor";
    public static final String[] TASKS = {"MarkorCreateNote", "MarkorEditNote", "MarkorMoveNote"};
    public final String task, note, text, goal;
    public final long seed;
    public final Map<String, String> initial = new LinkedHashMap<>();
    public final Map<String, String> expected = new LinkedHashMap<>();

    public WorkloadSpec(String task, long seed, String folder) {
        this.task = task;
        this.seed = seed;
        Random random = new Random(seed);
        note = "note_" + Long.toUnsignedString(random.nextLong(), 36) + ".txt";
        text = "AndroidWorld phone task " + Long.toUnsignedString(random.nextLong(), 36) + ".";
        initial.put("reference.txt", "Reference note. Leave this file unchanged.");
        initial.put("other.txt", "Other note. Leave this file unchanged.");
        String location = "inside the notebook folder " + folder;
        switch (task) {
            case "MarkorCreateNote":
                goal = "In Markor, " + location + ", create a new note named " + note
                        + " with exactly this text, including its final period (exclude the quotation marks): \"" + text + "\"";
                expected.putAll(initial);
                expected.put(note, text);
                break;
            case "MarkorEditNote":
                initial.put(note, "Original note content.");
                goal = "In Markor, " + location + ", edit " + note
                        + ". Replace all its text with exactly the following, including its final period (exclude the quotation marks): \"" + text + "\"";
                expected.putAll(initial);
                expected.put(note, text);
                break;
            case "MarkorMoveNote":
                initial.put("Source/" + note, text);
                initial.put("Destination/keep.txt", "Keep this destination note unchanged.");
                goal = "In Markor, " + location + ", move " + note
                        + " from the Source subfolder to the Destination subfolder.";
                expected.putAll(initial);
                expected.remove("Source/" + note);
                expected.put("Destination/" + note, text);
                break;
            default: throw new IllegalArgumentException("Unsupported task: " + task);
        }
    }

    public static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }

    public String evaluate(Map<String, String> actual) {
        if (!actual.keySet().equals(expected.keySet())) return "File set differs from the expected result.";
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            if (!normalize(entry.getValue()).equals(normalize(actual.get(entry.getKey())))) {
                return "Content mismatch: " + entry.getKey();
            }
        }
        return "";
    }

    public static String validName(String name) {
        if (name == null || name.isBlank() || name.equals(".") || name.equals("..")
                || name.contains("/") || name.contains("\\") || name.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid document name.");
        }
        return name;
    }
}
