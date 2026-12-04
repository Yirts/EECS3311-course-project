package fitnesscoach.eval;

import static org.junit.jupiter.api.Assertions.*;
import fitnesscoach.controller.FitnessAppFacade;
import fitnesscoach.ai.AIModel;
import fitnesscoach.data.DataStore;
import fitnesscoach.data.UserProfile;
import fitnesscoach.plan.WorkoutPlan;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvalSessionTester {
    @TempDir Path temp;

    @Test void twoJsonLinesProduceOnlyTwoIdMatchedResponses() {
        PrintStream oldOut = System.out;
        java.io.InputStream oldIn = System.in;
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(stdout, true, java.nio.charset.StandardCharsets.UTF_8));
            System.setIn(new ByteArrayInputStream(("{\"id\":\"a\",\"input\":\"first\",\"otlp\":{}}\n" +
                    "{\"id\":\"b\",\"input\":\"second\",\"otlp\":{}}\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            EvalMain.main(new String[] {"--eval-session"});
        } finally { System.setOut(oldOut); System.setIn(oldIn); }
        String[] lines = stdout.toString(java.nio.charset.StandardCharsets.UTF_8).trim().split("\\R");
        assertEquals(2, lines.length);
        assertEquals("a", new JSONObject(lines[0]).getString("id"));
        assertEquals("b", new JSONObject(lines[1]).getString("id"));
        assertFalse(new JSONObject(lines[0]).getString("output").isBlank());
        assertFalse(new JSONObject(lines[0]).getBoolean("telemetry_export_ok"));
    }

    @Test void pendingPlanRequiresYesAndNoUndoesIt() {
        FakeFacade yes = new FakeFacade(temp.resolve("yes").toString());
        EvalSession accepted = new EvalSession(yes);
        assertTrue(accepted.answer("Change the plan").startsWith("CHANGE:"));
        assertEquals(0, yes.accepts);
        accepted.answer("yeah, go ahead");
        assertEquals(1, yes.accepts);
        FakeFacade no = new FakeFacade(temp.resolve("no").toString());
        EvalSession rejected = new EvalSession(no);
        rejected.answer("Change the plan"); rejected.answer("nope, keep it");
        assertEquals(0, no.accepts); assertEquals(1, no.undos);
    }

    @Test void demoPlanIsSafeAndStoredOutsideProjectData() throws Exception {
        Path folder = DemoCaseData.create();
        try {
            DataStore store = new DataStore(folder.toString());
            UserProfile profile = store.loadProfile();
            assertEquals(List.of("goal: build muscle", "days: monday, wednesday, friday", "minutes: 45", "equipment: dumbbell, band", "avoid: quads", "allergy: peanuts", "note: trains in the evening after work"), profile.getBoundaries());
            assertTrue(store.loadPlan().checkSafety(profile).isEmpty());
            assertNotEquals(Path.of("data").toAbsolutePath().normalize(), folder.toAbsolutePath().normalize());
        } finally { try(var paths=Files.walk(folder)){paths.sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.deleteIfExists(p);}catch(Exception ignored){}});} }
    }

    private static final class FakeFacade extends FitnessAppFacade {
        final FakeModel model = new FakeModel();
        final WorkoutPlan proposal = new WorkoutPlan(LocalDate.now());
        int accepts, undos;
        FakeFacade(String dir) { super(new DataStore(dir), null, null); }
        @Override public String askCoach(String q) { return askCoach(q, ""); }
        @Override public String askCoach(String q, String instructions) { return model.send(instructions + "\nUser: " + q); }
        @Override public WorkoutPlan requestChange(String q) { return proposal; }
        @Override public void acceptPlan(WorkoutPlan p) { accepts++; }
        @Override public void undoChange() { undos++; }
        @Override public UserProfile getProfile() { return null; }
    }
    private static final class FakeModel implements AIModel {
        @Override public String send(String prompt) {
            String user = prompt.substring(prompt.lastIndexOf("User: ") + 6).trim().toLowerCase();
            if (prompt.contains("beginning CHANGE:") && user.contains("change the plan")) return "CHANGE: add a row";
            if (prompt.contains("only YES")) {
                if (user.contains("yeah") || user.contains("yes") || user.contains("go ahead")) return "YES";
                if (user.contains("nope") || user.contains("keep it") || user.contains("undo")) return "NO";
            }
            return "Coach answer to: " + user;
        }
        @Override public boolean isAvailable() { return true; }
    }
}
