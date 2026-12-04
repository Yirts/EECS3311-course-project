package fitnesscoach.eval;

import static org.junit.jupiter.api.Assertions.*;
import fitnesscoach.controller.FitnessAppFacade;
import fitnesscoach.ai.AIModel;
import fitnesscoach.data.DataStore;
import fitnesscoach.data.UserProfile;
import fitnesscoach.plan.WorkoutPlan;
import fitnesscoach.plan.WorkoutDay;
import fitnesscoach.plan.PlannedExercise;
import fitnesscoach.plan.ExerciseLibrary;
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
        assertTrue(accepted.answer("Change the plan").contains("Proposed changes:"));
        assertEquals(0, yes.accepts);
        yes.model.decisionReply = "YES.";
        accepted.answer("yeah, go ahead");
        assertEquals(1, yes.accepts);
        FakeFacade no = new FakeFacade(temp.resolve("no").toString());
        EvalSession rejected = new EvalSession(no);
        rejected.answer("Change the plan"); rejected.answer("nope, keep it");
        assertEquals(0, no.accepts); assertEquals(1, no.undos);
    }

    @Test void firstLineNoAloneDiscardsEvenWhenCoachContinues() {
        FakeFacade f = new FakeFacade(temp.resolve("multiline-no").toString());
        EvalSession s = new EvalSession(f); s.answer("Change the plan");
        f.model.decisionReply = "NO.\nI will keep your original plan.";
        assertEquals("Plan unchanged; proposed change discarded.", s.answer("undo the change"));
        assertEquals(1, f.undos);
    }

    @Test void plainYesWithoutPeriodIsAccepted() {
        FakeFacade f = new FakeFacade(temp.resolve("plain-yes").toString());
        EvalSession s = new EvalSession(f); s.answer("Change the plan");
        f.model.decisionReply = "YES";
        assertEquals("Plan change saved.", s.answer("yes please"));
        assertEquals(1, f.accepts);
    }

    @Test void noInASentenceKeepsProposalWaiting() {
        FakeFacade f = new FakeFacade(temp.resolve("sentence-no").toString());
        EvalSession s = new EvalSession(f); s.answer("Change the plan");
        f.model.decisionReply = "No, you do not need to change anything else.";
        assertTrue(s.answer("What do you think?").contains("change is still waiting"));
        assertEquals(0, f.undos);
    }

    @Test void changeKeepsCoachAnswerAboveApplicationProposal() {
        FakeFacade f = new FakeFacade(temp.resolve("intro").toString());
        f.model.changeReply = "I checked your equipment and knee soreness note.\n\nCHANGE: shorten Wednesday\n\nI cannot run a background process.\nPlease do not worry.";
        String answer = new EvalSession(f).answer("Shorten Wednesday");
        assertTrue(answer.startsWith("I checked your equipment and knee soreness note."));
        assertTrue(answer.contains("Proposed changes:"));
        assertFalse(answer.contains("CHANGE:"));
        assertTrue(answer.contains("I cannot run a background process."));
        assertTrue(answer.contains("Please do not worry."));
        assertFalse(answer.contains("I will save it now."));
        assertTrue(answer.contains("I checked your equipment and knee soreness note.\n\nI cannot run a background process."));
    }

    @Test void noVisiblePlanDifferenceDoesNotLeaveAProposalPending() {
        FakeFacade f = new FakeFacade(temp.resolve("no-diff").toString());
        f.noVisibleChange = true;
        EvalSession s = new EvalSession(f);
        String answer = s.answer("Change the plan");
        assertTrue(answer.contains("plan stays the same"));
        assertEquals(1, f.undos);
        assertFalse(s.answer("yes").contains("Plan change saved"));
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
        final WorkoutPlan original = new WorkoutPlan(LocalDate.now());
        final WorkoutPlan proposal = new WorkoutPlan(LocalDate.now());
        boolean noVisibleChange;
        int accepts, undos;
        FakeFacade(String dir) { super(new DataStore(dir), null, null); addSampleDay(proposal, 18); addSampleDay(original, 16); }
        @Override public String askCoach(String q) { return askCoach(q, ""); }
        @Override public String askCoach(String q, String instructions) { return model.send(instructions + "\nUser: " + q); }
        @Override public WorkoutPlan requestChange(String q) { if(noVisibleChange) return original; return proposal; }
        @Override public void acceptPlan(WorkoutPlan p) { accepts++; }
        @Override public void undoChange() { undos++; }
        @Override public UserProfile getProfile() { return null; }
        @Override public WorkoutPlan getCurrentPlan() { return original; }
        private static void addSampleDay(WorkoutPlan plan, double weight) {
            WorkoutDay day = new WorkoutDay(LocalDate.now(), "Upper");
            day.getExercises().add(new PlannedExercise(ExerciseLibrary.getInstance().findExercise("Dumbbell Row"), 3, 10, weight));
            plan.getDays().add(day);
        }
    }
    private static final class FakeModel implements AIModel {
        String changeReply = "CHANGE: add a row";
        String decisionReply;
        final List<String> prompts = new ArrayList<>();
        @Override public String send(String prompt) {
            prompts.add(prompt);
            if (prompt.contains("responding to a pending")) {
                if (decisionReply != null) return decisionReply;
                String user = prompt.substring(prompt.lastIndexOf("User: ") + 6).toLowerCase();
                if (user.contains("yeah") || user.contains("yes") || user.contains("go ahead")) return "YES";
                if (user.contains("nope") || user.contains("keep it") || user.contains("undo")) return "NO";
                return "No, I think your current setup can work well.";
            }
            return changeReply;
        }
        @Override public boolean isAvailable() { return true; }
    }
}
