package fitnesscoach.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import fitnesscoach.data.UserProfile;
import fitnesscoach.history.CheckIn;
import fitnesscoach.history.WorkoutHistory;

/**
 * Stage 3: the arguments the AI gives the agent's tools (calculator, search, history and remember), and what the
 * agent does when a model fails while it answers. Most tests read the tool result the agent sent back to the
 * fake model.
 */
class AgentToolTester {

    // ----- calculator tool -----

    @Test
    void calculatorAddsNumbersWithDecimals() {
        assertEquals("1.5 + 2.25 = 3.75", toolResult("TOOL calculator: 1.5 + 2.25"));
    }

    @Test
    void calculatorSubtractsNumbers() {
        assertEquals("2000 - 650 = 1350.0", toolResult("TOOL calculator: 2000 - 650"));
    }

    @Test
    void calculatorAddsAndSubtractsInOneSum() {
        assertEquals("2500 - 650 - 800 + 100 = 1150.0", toolResult("TOOL calculator: 2500 - 650 - 800 + 100"));
    }

    @Test
    void calculatorReadsNumbersWithTheirUnits() {
        assertEquals("450 kcal + 620 kcal = 1070.0", toolResult("TOOL calculator: 450 kcal + 620 kcal"));
    }

    @Test
    void calculatorRefusesAnOperatorItCanNotDo() {
        assertTrue(toolResult("TOOL calculator: 3 * 400").startsWith("The calculator adds numbers"),
                "it should explain how to use it instead of answering 3");
    }

    @Test
    void calculatorRefusesInputWithNoNumbers() {
        assertTrue(toolResult("TOOL calculator: lots of food").startsWith("The calculator adds numbers"));
    }

    @Test
    void calculatorRefusesASumThatEndsWithAPlus() {
        assertTrue(toolResult("TOOL calculator: 450 +").startsWith("The calculator adds numbers"));
    }

    @Test
    void calculatorTargetsWithoutAProfileSaysThereAreNone() {
        assertEquals("There is no profile yet, so there are no targets.", toolResult("TOOL calculator: targets"));
    }

    @Test
    void calculatorTargetsUseTheProfile() {
        FakeModel model = new FakeModel("TOOL calculator: targets", "done");
        FitnessAgent agent = new FitnessAgent(model, null, new WorkoutHistory());

        agent.answerQuestion("What are my targets?", new UserProfile(25, 180, 80, "beginner"), null);

        // (10 * 80 kg + 6.25 * 180 cm - 5 * 25 years - 78) * 1.2 with no workout days = 2066 calories
        assertTrue(model.prompts.get(1).contains("Daily targets: 2066 calories, 144 g protein"));
    }

    // ----- search tool -----

    @Test
    void searchWithAMuscleThatDoesNotExistListsTheRealMuscles() {
        assertTrue(toolResult("TOOL search: wings | dumbbell").contains("The muscle has to be one of: back, biceps"));
    }

    @Test
    void searchWithNoEquipmentStillFindsBodyweightExercises() {
        String result = toolResult("TOOL search: chest");

        assertTrue(result.contains("Push Up"));
        assertFalse(result.contains("needs barbell"));
    }

    @Test
    void searchIgnoresUpperCaseAndExtraSpaces() {
        assertTrue(toolResult("TOOL search:   CHEST  |  Dumbbell ").contains("Dumbbell Bench Press"));
    }

    // ----- history tool -----

    @Test
    void historyWithAWordForTheDaysUsesOneWeek() {
        assertTrue(toolResult("TOOL history: lots").startsWith("Workouts in the last 7 days"));
    }

    @Test
    void historyWithZeroDaysUsesOneWeek() {
        assertTrue(toolResult("TOOL history: 0").startsWith("Workouts in the last 7 days"));
    }

    @Test
    void historyWithANegativeNumberUsesOneWeek() {
        assertTrue(toolResult("TOOL history: -3").startsWith("Workouts in the last 7 days"));
    }

    @Test
    void historyWithOneDayStillShowsToday() {
        WorkoutHistory history = new WorkoutHistory();
        history.addCheckIn(new CheckIn(LocalDate.now(), 8, 5, 1, 1, "felt great"));

        String result = toolResult("TOOL history: 1", history);

        assertTrue(result.contains(LocalDate.now() + ": score 100 out of 100, comments: felt great"));
    }

    @Test
    void historyListsTheCheckInsWithTheirScores() {
        WorkoutHistory history = new WorkoutHistory();
        history.addCheckIn(new CheckIn(LocalDate.now().minusDays(1), 5, 2, 4, 4, "tired"));

        assertTrue(toolResult("TOOL history: 7", history).contains("score 34 out of 100, comments: tired"));
    }

    // ----- remember tool -----

    @Test
    void rememberWithNothingToRememberSavesNothing() {
        FakeModel model = new FakeModel("TOOL remember:", "done");
        FitnessAgent agent = new FitnessAgent(model, null, new WorkoutHistory());

        agent.answerQuestion("Hi");

        assertFalse(agent.getMemory().contains(""), "an empty fact should not be saved");
        assertTrue(model.prompts.get(1).contains("Nothing was saved"));
    }

    @Test
    void rememberingTheSameFactTwiceKeepsOneCopy() {
        FakeModel model = new FakeModel("TOOL remember: the user trains at home", "TOOL remember: the user trains at home",
                "done");
        FitnessAgent agent = new FitnessAgent(model, null, new WorkoutHistory());

        agent.answerQuestion("I train at home.");

        assertEquals(1, agent.getMemory().stream().filter(fact -> fact.equals("the user trains at home")).count());
    }

    @Test
    void rememberToolDropsTheOldestFactWhenTheMemoryIsFull() {
        FakeModel model = new FakeModel("TOOL remember: the newest fact", "done");
        FitnessAgent agent = new FitnessAgent(model, null, new WorkoutHistory());
        for (int i = 0; i < 50; i++) {
            agent.getMemory().add("fact " + i);
        }

        agent.answerQuestion("Hi");

        assertEquals(50, agent.getMemory().size());
        assertTrue(agent.getMemory().contains("the newest fact"));
        assertFalse(agent.getMemory().contains("fact 0"));
    }

    // ----- reading the tool request -----

    @Test
    void aToolRequestStopsAtTheEndOfItsLine() {
        assertTrue(toolResult("TOOL history: 14\nThen I will look at your plan.").startsWith("Workouts in the last 14 days"));
    }

    // ----- a model that fails while it answers -----

    @Test
    void whenTheMainModelFailsTheBackupModelAnswers() {
        FitnessAgent agent = new FitnessAgent(new BrokenModel(), new FakeModel("from llama"), new WorkoutHistory());

        assertEquals("from llama", agent.answerQuestion("Hi"));
    }

    @Test
    void whenEveryModelFailsTheCoachSaysItIsOffline() {
        FitnessAgent agent = new FitnessAgent(new BrokenModel(), new BrokenModel(), new WorkoutHistory());

        assertTrue(agent.answerQuestion("Hi").contains("offline"));
    }

    @Test
    void aFailingModelStillGivesAPlan() {
        FitnessAgent agent = new FitnessAgent(new BrokenModel(), null, new WorkoutHistory());

        // the starter week is used, the same as when no model can be reached
        assertFalse(agent.buildPlan(new UserProfile(25, 180, 80, "beginner"), 1).getDays().isEmpty());
    }

    @Test
    void aModelThatFailsAfterAToolRequestHandsTheWorkToTheBackup() {
        FakeModel llama = new FakeModel("You did no workouts this week.");
        FitnessAgent agent = new FitnessAgent(new BrokenModel("TOOL history: 7"), llama, new WorkoutHistory());

        assertEquals("You did no workouts this week.", agent.answerQuestion("How many workouts did I do?"));
        assertTrue(llama.prompts.get(0).contains("Workouts in the last 7 days"), "the backup gets the tool result too");
    }

    // the tool result the agent sends back after the fake model asks for this tool
    private String toolResult(String toolRequest) {
        return toolResult(toolRequest, new WorkoutHistory());
    }

    private String toolResult(String toolRequest, WorkoutHistory history) {
        FakeModel model = new FakeModel(toolRequest, "done");
        new FitnessAgent(model, null, history).answerQuestion("a question");
        String prompt = model.prompts.get(1);
        int start = prompt.indexOf("Tool result:\n") + "Tool result:\n".length();
        int end = prompt.indexOf("\nUse this result", start);
        return prompt.substring(start, end).trim();
    }
}

// a model that says it is available but fails when it is asked, like Claude with no internet or an API error.
// It can give some replies first, and then it fails
class BrokenModel implements AIModel {
    private final List<String> replies = new ArrayList<>();

    BrokenModel(String... repliesBeforeFailing) {
        replies.addAll(List.of(repliesBeforeFailing));
    }

    @Override
    public String send(String prompt) {
        if (!replies.isEmpty()) {
            return replies.remove(0);
        }
        throw new IllegalStateException("the model could not be reached");
    }

    @Override
    public boolean isAvailable() {
        return true;
    }
}
