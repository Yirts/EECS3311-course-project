package fitnesscoach.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import fitnesscoach.ai.AIModel;
import fitnesscoach.controller.FitnessAppFacade;
import fitnesscoach.data.DataStore;

class CommandLineAppTester {
    // one workout from another app, with one exercise the library knows and one it doesn't
    private static final String CSV = "Date,Exercise Name,Reps,Weight\n"
            + "2026-11-02,Push Up,10,0\n"
            + "2026-11-02,Mystery Lift,8,20\n";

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

    // ----- options -----

    @Test
    void optionsBeforeTheCommandAreRead() {
        HashMap<String, String> options = new HashMap<>();
        String command = CommandLineApp.readOptions(new String[] {"--llm", "llama", "--input", "task.txt"}, options);
        assertEquals("llama", options.get("llm"));
        assertEquals("task.txt", options.get("input"));
        assertEquals("", command);
    }

    @Test
    void optionsWithOneDashAndTheLlmApiNameWorkToo() {
        HashMap<String, String> options = new HashMap<>();
        CommandLineApp.readOptions(new String[] {"-LLMAPI", "claude", "-input", "task.txt"}, options);
        assertEquals("claude", options.get("llm"));
        assertEquals("task.txt", options.get("input"));
    }

    @Test
    void aCommandKeepsItsOwnFlags() {
        HashMap<String, String> options = new HashMap<>();
        String command = CommandLineApp.readOptions(new String[] {"--llm", "llama", "plan", "generate", "--weeks", "8"},
                options);
        assertEquals("plan generate --weeks 8", command);
        assertEquals(1, options.size());
    }

    @Test
    void aCommandWithNoOptionsIsLeftAsItIs() {
        HashMap<String, String> options = new HashMap<>();
        assertEquals("plan show", CommandLineApp.readOptions(new String[] {"plan", "show"}, options));
        assertTrue(options.isEmpty());
    }

    // ----- task files -----

    @Test
    void aTaskFileWithACommandUsesTheNextLinesAsTheAnswers() throws IOException {
        Path csv = write("history.csv", CSV);
        Path task = write("task.txt", "import " + csv + "\n\nn\n"); // leave Mystery Lift out, then don't import
        makeCli(new ScriptedModel()).runTaskFile(task.toString());

        String printed = output.toString();
        assertTrue(printed.contains("Task: fitagent import"));
        assertTrue(printed.contains("Import these workouts? (y/n): n"), "each answer is shown after its question");
        assertTrue(printed.contains("Nothing was imported."));
    }

    @Test
    void aTaskFileCanAnswerYesAndFinishTheCommand() throws IOException {
        Path csv = write("history.csv", CSV);
        Path task = write("task.txt", "fitagent import " + csv + "\n\ny\n");
        makeCli(new ScriptedModel()).runTaskFile(task.toString());

        assertTrue(output.toString().contains("Imported 1 workout"));
        assertEquals(1, new DataStore(folder.toString()).loadHistory().getLogs().size());
    }

    @Test
    void aTaskFileThatRunsOutOfAnswersStopsWithoutCrashing() throws IOException {
        Path csv = write("history.csv", CSV);
        Path task = write("task.txt", "import " + csv + "\n"); // no answers at all
        makeCli(new ScriptedModel()).runTaskFile(task.toString());

        String printed = output.toString();
        assertTrue(printed.contains("The answers ran out, so the command stopped at this question."));
        assertFalse(printed.contains("Nothing was imported."));
        assertTrue(new DataStore(folder.toString()).loadHistory().getLogs().isEmpty());
    }

    @Test
    void typedInputThatEndsEarlyStopsWithoutCrashing() throws IOException {
        Path csv = write("history.csv", CSV);
        InputStream normalInput = System.in;
        System.setIn(new ByteArrayInputStream(new byte[0])); // like piping in an empty file
        try {
            makeCli(new ScriptedModel()).runCommand("import " + csv);
        } finally {
            System.setIn(normalInput);
        }
        assertTrue(output.toString().contains("The answers ran out, so the command stopped at this question."));
    }

    @Test
    void aTaskInPlainWordsGoesToTheAiCoach() throws IOException {
        ScriptedModel model = new ScriptedModel("Start with Goblet Squats, 3 sets of 10 reps.");
        Path task = write("task.txt", "I am new to the gym.\nWhat should I do for my legs?\n");
        makeCli(model).runTaskFile(task.toString());

        String printed = output.toString();
        assertTrue(printed.contains("Task: I am new to the gym. What should I do for my legs?"));
        assertTrue(printed.contains("Coach: Start with Goblet Squats, 3 sets of 10 reps."));
        assertTrue(model.prompts.get(0).contains("What should I do for my legs?"));
    }

    @Test
    void notesInATaskFileAreSkipped() throws IOException {
        Path task = write("task.txt", "# shows the plan\n\nplan show\n");
        makeCli(new ScriptedModel()).runTaskFile(task.toString());
        assertTrue(output.toString().contains("There is no plan yet."));
    }

    @Test
    void aMissingTaskFileIsReported() {
        makeCli(new ScriptedModel()).runTaskFile(folder.resolve("nothing.txt").toString());
        assertTrue(output.toString().contains("Could not read the task file"));
    }

    @Test
    void anEmptyTaskFileIsReported() throws IOException {
        Path task = write("task.txt", "# only a note\n\n");
        makeCli(new ScriptedModel()).runTaskFile(task.toString());
        assertTrue(output.toString().contains("has no task in it"));
    }

    // a CLI with its data in the temp folder and a scripted AI model
    private CommandLineApp makeCli(ScriptedModel model) {
        return new CommandLineApp(new FitnessAppFacade(new DataStore(folder.toString()), model, null));
    }

    private Path write(String name, String text) throws IOException {
        Path file = folder.resolve(name);
        Files.writeString(file, text);
        return file;
    }
}

// an AI model that gives the replies it was made with and remembers the prompts it got
class ScriptedModel implements AIModel {
    List<String> replies = new ArrayList<>();
    List<String> prompts = new ArrayList<>();

    ScriptedModel(String... replies) {
        this.replies.addAll(List.of(replies));
    }

    @Override
    public String send(String prompt) {
        prompts.add(prompt);
        if (replies.isEmpty()) {
            return "OK";
        }
        return replies.remove(0);
    }

    @Override
    public boolean isAvailable() {
        return true;
    }
}
