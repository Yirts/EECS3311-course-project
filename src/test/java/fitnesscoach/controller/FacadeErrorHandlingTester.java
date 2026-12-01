package fitnesscoach.controller;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import fitnesscoach.ai.AIModel;
import fitnesscoach.data.DataStore;
import fitnesscoach.data.UserProfile;
import fitnesscoach.history.CheckIn;
import fitnesscoach.history.SetLog;
import fitnesscoach.plan.ExerciseLibrary;
import fitnesscoach.plan.PlannedExercise;
import fitnesscoach.plan.WorkoutDay;
import fitnesscoach.plan.WorkoutPlan;

/**
 * Stage 3: what the facade does with actions in the wrong order, missing data and AI models that fail, plus
 * the facade, agent, history and data store working together across a restart.
 */
class FacadeErrorHandlingTester {
    @TempDir
    Path folder;

    // ----- actions in the wrong order or without the data they need -----

    @Test
    void swapOptionsWithoutAProfileAskForTheProfile() {
        FitnessAppFacade app = makeApp(new FakeModel());
        PlannedExercise row = new PlannedExercise(ExerciseLibrary.getInstance().findExercise("Dumbbell Row"), 3, 10, 20);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> app.findSwapOptions(row, "boring"));
        assertEquals("Please finish your profile first.", error.getMessage());
    }

    @Test
    void swappingWithoutAPlanAsksForAPlan() {
        FitnessAppFacade app = makeAppWithProfile(new FakeModel());
        PlannedExercise row = new PlannedExercise(ExerciseLibrary.getInstance().findExercise("Dumbbell Row"), 3, 10, 20);

        assertThrows(IllegalStateException.class, () -> app.swapExercise(row, "Cable Row", true));
    }

    @Test
    void mealIdeasWithoutAProfileAskForTheProfile() {
        FitnessAppFacade app = makeApp(new FakeModel());

        assertThrows(IllegalStateException.class, () -> app.getMealIdeas("I like rice"));
    }

    @Test
    void mealIdeasWithNoPreferencesStillWork() {
        FitnessAppFacade app = makeAppWithProfile(new FakeModel(THREE_MEALS));

        assertEquals(3, app.getMealIdeas(null).size());
    }

    @Test
    void aBlankQuestionIsNotSentToTheCoach() {
        FakeModel model = new FakeModel();
        FitnessAppFacade app = makeAppWithProfile(model);

        assertThrows(IllegalArgumentException.class, () -> app.askCoach("   "));
        assertTrue(model.prompts.isEmpty());
    }

    @Test
    void anOverrideWeightPastTheLimitIsRefused() {
        FitnessAppFacade app = makeAppWithTodaysRows(new FakeModel());
        PlannedExercise row = app.getCurrentPlan().getDays().get(0).getExercises().get(0);

        assertThrows(IllegalArgumentException.class, () -> app.overrideWeight(row, 500.5));
        assertThrows(IllegalArgumentException.class, () -> app.overrideWeight(row, -1));
        assertEquals(20.0, row.getWeightKg(), "the weight did not change");
    }

    // ----- the check-in score limits (F07) -----

    @Test
    void aScoreOfExactly55KeepsTodaysWorkout() {
        FakeModel model = new FakeModel();
        FitnessAppFacade app = makeAppWithTodaysRows(model);
        WorkoutDay before = app.getCurrentPlan().getTodaysWorkout();

        WorkoutDay today = app.submitDailyCheckIn(new CheckIn(LocalDate.now(), 5.6, 3, 3, 3, ""));

        assertSame(before, today);
        assertTrue(model.prompts.isEmpty(), "a normal day does not ask the AI");
    }

    @Test
    void aScoreOfExactly85KeepsTodaysWorkout() {
        FakeModel model = new FakeModel();
        FitnessAppFacade app = makeAppWithTodaysRows(model);
        WorkoutDay before = app.getCurrentPlan().getTodaysWorkout();

        assertSame(before, app.submitDailyCheckIn(new CheckIn(LocalDate.now(), 7.2, 5, 2, 2, "")));
    }

    @Test
    void aScoreOf54AsksTheAiToChangeTodaysWorkout() {
        FakeModel model = new FakeModel("DAY " + LocalDate.now() + ": Back, lighter\nDumbbell Row | 2 | 10 | 20");
        FitnessAppFacade app = makeAppWithTodaysRows(model);

        WorkoutDay today = app.submitDailyCheckIn(new CheckIn(LocalDate.now(), 5.28, 3, 3, 3, ""));

        assertEquals(1, model.prompts.size());
        assertEquals(2, today.getExercises().get(0).getSets());
    }

    @Test
    void aScoreOf86AsksTheAiToChangeTodaysWorkout() {
        FakeModel model = new FakeModel("DAY " + LocalDate.now() + ": Back, a bit harder\nDumbbell Row | 4 | 10 | 20");
        FitnessAppFacade app = makeAppWithTodaysRows(model);

        app.submitDailyCheckIn(new CheckIn(LocalDate.now(), 7.52, 5, 2, 2, ""));

        assertEquals(1, model.prompts.size());
    }

    // ----- AI models that are offline or fail -----

    @Test
    void anUnsafePlanKeepsItsWarningsWhenTheAiGoesOfflineBeforeFixingIt() {
        // the plan has a barbell exercise the user has no barbell for, and then the AI can't be reached to fix it
        FadingModel model = new FadingModel(1, "DAY monday: Legs\nBarbell Squat | 3 | 5 | 60");
        FitnessAppFacade app = makeAppWithProfile(model);

        WorkoutPlan plan = app.generatePlan(1);

        assertTrue(plan.getDays().get(0).getNote().contains("Warning:"));
        assertTrue(plan.getDays().get(0).getNote().contains("barbell"));
    }

    @Test
    void theCoachIsOfflineWhenTheModelFailsWhileAnswering() {
        FitnessAppFacade app = new FitnessAppFacade(new DataStore(folder.toString()), new FailingModel(), new FailingModel());

        assertTrue(app.askCoach("How do I squat?").contains("offline"));
    }

    @Test
    void aPlaceholderKeyAndNoLlamaStartsTheAppOffline() throws IOException {
        // the normal start reads .env: Claude has no real key and nothing is listening at the Llama address
        Path env = folder.resolve(".env");
        Files.writeString(env, "ANTHROPIC_API_KEY=YOUR_LOCAL_API_KEY_HERE\nCLAUDE_MODEL=claude-sonnet-5\nOLLAMA_URL=http://localhost:1\n");
        FitnessAppFacade app = new FitnessAppFacade(folder.toString(), env.toString());

        assertTrue(app.askCoach("How do I squat?").contains("offline"));
    }

    // ----- the parts working together across a restart -----

    @Test
    void aFinishedWorkoutAndTheCoachsMemoryAreThereAfterARestart() {
        FakeModel firstRun = new FakeModel("TOOL remember: the user trains before work", "Noted, mornings it is.");
        FitnessAppFacade app = makeAppWithTodaysRows(firstRun);
        app.askCoach("I train before work.");
        app.startWorkout();
        for (int i = 0; i < 3; i++) {
            app.logSet(new SetLog("Dumbbell Row", 10, 20, 7));
        }
        app.finishWorkout();

        // a new facade on the same folder is like closing and opening the app
        FakeModel secondRun = new FakeModel("TOOL history: 7", "You rowed 20 kg today.");
        FitnessAppFacade restarted = makeApp(secondRun);
        restarted.askCoach("What did I do today?");

        assertTrue(secondRun.prompts.get(0).contains("the user trains before work"), "the memory was loaded");
        assertTrue(secondRun.prompts.get(1).contains("Dumbbell Row 10 x 20.0 kg"), "the history tool sees the workout");
        assertEquals(22.5, restarted.getCurrentPlan().getDays().get(1).getExercises().get(0).getWeightKg(),
                "next week's row went up 2.5 kg");
    }

    private static final String THREE_MEALS = "Chicken rice bowl | chicken, rice, broccoli | 650 | 45\n"
            + "Greek yogurt bowl | greek yogurt, berries, oats | 450 | 30\n"
            + "Salmon and potatoes | salmon, potatoes, green beans | 700 | 42";

    // a facade with its data in the temp folder and a fake AI model
    private FitnessAppFacade makeApp(AIModel model) {
        return new FitnessAppFacade(new DataStore(folder.toString()), model, null);
    }

    // a facade that starts with a saved beginner profile that has no equipment
    private FitnessAppFacade makeAppWithProfile(AIModel model) {
        new DataStore(folder.toString()).saveProfile(new UserProfile(25, 180, 80, "beginner"));
        return makeApp(model);
    }

    // a facade with a saved profile and a plan with Dumbbell Row (3 sets of 10 at 20 kg) today and a week from today
    private FitnessAppFacade makeAppWithTodaysRows(AIModel model) {
        WorkoutPlan plan = new WorkoutPlan(LocalDate.now());
        plan.getDays().add(rowDay(LocalDate.now()));
        plan.getDays().add(rowDay(LocalDate.now().plusWeeks(1)));
        new DataStore(folder.toString()).savePlan(plan);
        UserProfile profile = new UserProfile(25, 180, 80, "beginner");
        profile.addBoundary("equipment: dumbbell");
        new DataStore(folder.toString()).saveProfile(profile);
        return makeApp(model);
    }

    private WorkoutDay rowDay(LocalDate date) {
        WorkoutDay day = new WorkoutDay(date, "Back");
        day.getExercises().add(new PlannedExercise(ExerciseLibrary.getInstance().findExercise("Dumbbell Row"), 3, 10, 20));
        return day;
    }
}

// an AI model that answers a few times and then can't be reached any more, like losing the internet
class FadingModel implements AIModel {
    private final List<String> replies;
    private int answersLeft;

    FadingModel(int answers, String... replies) {
        this.answersLeft = answers;
        this.replies = new ArrayList<>(List.of(replies));
    }

    @Override
    public String send(String prompt) {
        answersLeft--;
        return replies.remove(0);
    }

    @Override
    public boolean isAvailable() {
        return answersLeft > 0;
    }
}

// an AI model that says it is available but throws when it is asked, like an API error
class FailingModel implements AIModel {
    @Override
    public String send(String prompt) {
        throw new IllegalStateException("the model could not be reached");
    }

    @Override
    public boolean isAvailable() {
        return true;
    }
}
