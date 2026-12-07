import edu.cs211.androidworld.WorkloadSpec;
import java.util.*;

public final class WorkloadSpecTest {
    private static int assertions;
    private static void check(boolean condition, String message) {
        assertions++; if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] arguments) {
        for (String task : WorkloadSpec.TASKS) {
            for (long seed : new long[]{0, 30, -1, Long.MAX_VALUE}) {
                WorkloadSpec spec = new WorkloadSpec(task, seed, "aw_1234567890abcdef");
                WorkloadSpec same = new WorkloadSpec(task, seed, "aw_1234567890abcdef");
                check(spec.initial.equals(same.initial) && spec.expected.equals(same.expected), "Seed must reproduce fixtures");
                check(spec.evaluate(spec.expected).isEmpty(), "Expected outcome must pass");
                check(!spec.evaluate(spec.initial).isEmpty(), "Unperformed task must fail");
                Map<String, String> damaged = new LinkedHashMap<>(spec.expected);
                damaged.put("reference.txt", "changed");
                check(!spec.evaluate(damaged).isEmpty(), "Distractor damage must fail");
                damaged = new LinkedHashMap<>(spec.expected); damaged.put("extra.txt", "unexpected");
                check(!spec.evaluate(damaged).isEmpty(), "Unexpected file must fail");
                damaged = new LinkedHashMap<>(spec.expected); damaged.remove("reference.txt");
                check(!spec.evaluate(damaged).isEmpty(), "Missing distractor must fail");
                check(!spec.note.contains("/") && spec.note.endsWith(".txt"), "Generated names must be safe");
            }
        }
        for (String unsafe : new String[]{"", " ", "..", ".", "../x", "x/y", "x\\y", "x\0"}) {
            boolean rejected = false;
            try { WorkloadSpec.validName(unsafe); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "Unsafe document name must be rejected");
        }
        check(WorkloadSpec.normalize("hello\r\nworld\n").equals("hello\nworld"), "Normalize Android newlines");
        boolean rejected = false;
        try { new WorkloadSpec("NotATask", 1, "test"); } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "Unsupported task must be rejected");
        System.out.println("PASS: " + assertions + " deterministic fixture, negative evaluator and path-boundary assertions.");
    }
}
