package fitnesscoach.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import fitnesscoach.controller.FitnessAppFacade;
import fitnesscoach.data.DataStore;
import fitnesscoach.data.UserProfile;
import fitnesscoach.plan.ExerciseLibrary;
import fitnesscoach.plan.PlannedExercise;
import fitnesscoach.plan.WorkoutDay;
import fitnesscoach.plan.WorkoutPlan;

/**
 * Stage 3: the CLI commands run from task files, the way the standalone agent runs them, with a scripted AI model
 * and the data in a temp folder. Each test checks what is printed and what is saved.
 */
class CommandLineCommandsTester {
    @TempDir
    Path folder;

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private PrintStream normalOutput;

    @BeforeEach
    void catchOutput() {
        normalOutput = System.out;
        System.setOut(new PrintStream(output, true));
    }

    @AfterEach
    void restoreOutput() {
        System.setOut(normalOutput);
    }

    // ----- profile setup (F01) -----

    @Test
    void profileSetupFromATaskFileSavesTheProfileAndItsBoundaries() throws IOException {
        ScriptedModel model = new ScriptedModel("goal: build muscle\nequipment: dumbbell\ndays: monday, thursday");
        runTask(model, "profile setup\n25\n180\n80\nbeginner\nI want to build muscle with my dumbbells on mondays and thursdays\nyes\n");

        UserProfile saved = savedData().loadProfile();
        assertTrue(output.toString().contains("Your profile is saved."));
        assertEquals("build muscle", saved.getGoal());
        assertEquals(2, saved.getAvailableDays().size());
    }

    @Test
    void profileSetupAsksAgainWhenTheAgeIsNotANumber() throws IOException {
        runTask(new ScriptedModel("goal: get stronger"), "profile setup\ntwenty\n25\n180\n80\nbeginner\nget stronger\nyes\n");

        assertTrue(output.toString().contains("Please type a number."));
        assertEquals(25, savedData().loadProfile().getAge());
    }

    @Test
    void profileSetupWithAnUnrealisticAgeSavesNothing() throws IOException {
        ScriptedModel model = new ScriptedModel();
        runTask(model, "profile setup\n5\n180\n80\nbeginner\nnotes\n");

        assertTrue(output.toString().contains("Age must be 13 to 100"));
        assertNull(savedData().loadProfile());
        assertTrue(model.prompts.isEmpty(), "the AI is not asked about a profile that failed the check");
    }

    @Test
    void profileSetupAnswersTheAisFollowUpQuestion() throws IOException {
        ScriptedModel model = new ScriptedModel("question: How bad is the knee pain?", "goal: build muscle\navoid: quads");
        runTask(model, "profile setup\n25\n180\n80\nbeginner\nmy knee hurts\nIt hurts on stairs\nyes\n");

        assertTrue(model.prompts.get(1).contains("It hurts on stairs"), "the answer goes back to the AI");
        assertTrue(savedData().loadProfile().getBoundaries().contains("avoid: quads"));
    }

    // ----- plans (F02, F03) -----

    @Test
    void planGenerateWithTooManyWeeksIsRefused() throws IOException {
        saveProfile();
        runCommand(new ScriptedModel(), "plan generate --weeks 13");

        assertTrue(output.toString().contains("A plan can be 1 to 12 weeks long."));
    }

    @Test
    void planGenerateWithAWordForTheWeeksIsRefused() throws IOException {
        saveProfile();
        runCommand(new ScriptedModel(), "plan generate --weeks two");

        assertTrue(output.toString().contains("The number of weeks must be a whole number"));
    }

    @Test
    void planGenerateWithoutAProfileSaysSo() throws IOException {
        runCommand(new ScriptedModel(), "plan generate --weeks 4");

        assertTrue(output.toString().contains("You need a profile first."));
    }

    @Test
    void planGenerateAndAcceptSavesThePlan() throws IOException {
        saveProfile();
        runTask(new ScriptedModel("DAY monday: Upper body\nPush Up | 3 | 10 | 0"), "plan generate --weeks 2\na\n");

        assertTrue(output.toString().contains("Your plan is saved."));
        assertEquals(2, savedData().loadPlan().getDays().size());
    }

    @Test
    void planGenerateAndCancelSavesNothing() throws IOException {
        saveProfile();
        runTask(new ScriptedModel("DAY monday: Upper body\nPush Up | 3 | 10 | 0"), "plan generate --weeks 2\nc\n");

        assertTrue(output.toString().contains("Nothing was saved."));
        assertNull(savedData().loadPlan());
    }

    @Test
    void planChangeWithoutAPlanSaysSo() throws IOException {
        runCommand(new ScriptedModel(), "plan change \"only 30 minutes on tuesday\"");

        assertTrue(output.toString().contains("You don't have a plan yet."));
    }

    // ----- check-in and workouts (F07, F05, F06) -----

    @Test
    void aCheckInWithASliderOutOfRangeIsNotSaved() throws IOException {
        saveProfile();
        runCommand(new ScriptedModel(), "checkin --sleep 7 --energy 9 --stress 2 --soreness 2 --comments none");

        assertTrue(output.toString().contains("must be between 1 and 5. The check-in was not saved."));
        assertTrue(savedData().loadHistory().getCheckIns().isEmpty());
    }

    @Test
    void loggingASetWithoutAWorkoutSaysToStartOne() throws IOException {
        runCommand(new ScriptedModel(), "workout log --reps 8 --weight 60 --difficulty 7");

        assertTrue(output.toString().contains("Start a workout first"));
    }

    @Test
    void aWholeWorkoutFromStartToFinish() throws IOException {
        saveProfileAndTodaysRows();
        CommandLineApp cli = makeCli(new ScriptedModel());
        cli.runTaskFile(write("start.txt", "workout start\nn\n").toString()); // no check-in first
        for (int i = 0; i < 3; i++) {
            cli.runCommand("workout log --reps 10 --weight 20 --difficulty 7");
        }
        cli.runCommand("workout finish");

        String printed = output.toString();
        assertTrue(printed.contains("Today's workout:"));
        assertTrue(printed.contains("Workout done: 3 sets, 600.0 kg lifted in total."));
        assertEquals(1, savedData().loadHistory().getLogs().size());
        assertEquals(22.5, savedData().loadPlan().getDays().get(1).getExercises().get(0).getWeightKg(),
                "next week's Dumbbell Row went up 2.5 kg");
    }

    @Test
    void aSetWithTooManyRepsIsNotLogged() throws IOException {
        saveProfileAndTodaysRows();
        CommandLineApp cli = makeCli(new ScriptedModel());
        cli.runTaskFile(write("start.txt", "workout start\nn\n").toString());
        cli.runCommand("workout log --reps 101 --weight 20 --difficulty 7");

        assertTrue(output.toString().contains("Reps must be between 0 and 100. The set was not logged."));
    }

    // ----- dashboard, coach and nutrition (F08, F09, F10) -----

    @Test
    void progressForAnExerciseThatIsNotInTheLibrarySaysSo() throws IOException {
        runCommand(new ScriptedModel(), "progress --exercise \"Snow Angel\"");

        assertTrue(output.toString().contains("Snow Angel is not in the exercise library"));
    }

    @Test
    void progressWithABodyWeightThatIsNotANumberSaysSo() throws IOException {
        saveProfile();
        runCommand(new ScriptedModel(), "progress --bodyweight heavy");

        assertTrue(output.toString().contains("--bodyweight must be a number"));
    }

    @Test
    void chatWithAQuestionPrintsTheCoachsAnswer() throws IOException {
        runCommand(new ScriptedModel("Keep your back straight and push through your heels."), "chat \"How do I squat?\"");

        assertTrue(output.toString().contains("Coach: Keep your back straight and push through your heels."));
    }

    @Test
    void nutritionTargetsWithoutAProfileSaysToMakeOne() throws IOException {
        runCommand(new ScriptedModel(), "nutrition targets");

        assertTrue(output.toString().contains("Please set up your profile first. Run \"fitagent profile setup\"."));
    }

    @Test
    void anUnknownCommandPointsToTheHelp() throws IOException {
        runCommand(new ScriptedModel(), "dance");

        assertTrue(output.toString().contains("Unknown command: dance"));
        assertTrue(output.toString().contains("fitagent help"));
    }

    @Test
    void helpListsTheOptionsAndTheCommands() throws IOException {
        runCommand(new ScriptedModel(), "help");

        String printed = output.toString();
        assertTrue(printed.contains("--input task.txt"));
        assertTrue(printed.contains("report weekly"));
    }

    // runs one command whose questions are answered by the next lines of the task
    private void runTask(ScriptedModel model, String task) throws IOException {
        makeCli(model).runTaskFile(write("task.txt", task).toString());
    }

    private void runCommand(ScriptedModel model, String command) {
        makeCli(model).runCommand(command);
    }

    private CommandLineApp makeCli(ScriptedModel model) {
        return new CommandLineApp(new FitnessAppFacade(new DataStore(folder.toString()), model, null));
    }

    private void saveProfile() {
        UserProfile profile = new UserProfile(25, 180, 80, "beginner");
        profile.addBoundary("equipment: dumbbell");
        savedData().saveProfile(profile);
    }

    // a profile and a plan with Dumbbell Row (3 sets of 10 at 20 kg) today and a week from today
    private void saveProfileAndTodaysRows() {
        saveProfile();
        WorkoutPlan plan = new WorkoutPlan(LocalDate.now());
        for (LocalDate date : new LocalDate[] {LocalDate.now(), LocalDate.now().plusWeeks(1)}) {
            WorkoutDay day = new WorkoutDay(date, "Back");
            day.getExercises().add(new PlannedExercise(ExerciseLibrary.getInstance().findExercise("Dumbbell Row"), 3, 10, 20));
            plan.getDays().add(day);
        }
        savedData().savePlan(plan);
    }

    private DataStore savedData() {
        return new DataStore(folder.toString());
    }

    private Path write(String name, String text) throws IOException {
        Path file = folder.resolve(name);
        Files.writeString(file, text);
        return file;
    }
}
