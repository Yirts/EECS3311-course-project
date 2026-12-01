package fitnesscoach.data;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import fitnesscoach.history.SetLog;
import fitnesscoach.history.WorkoutLog;

/** Stage 3: CSV files from other apps that are empty, oddly formatted or have rows that can't be used (F12). */
class CsvImportTester {
    @TempDir
    Path folder;

    @Test
    void anEmptyFileIsRefused() throws IOException {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> read(""));
        assertTrue(error.getMessage().contains("is empty"));
    }

    @Test
    void aFileWithOnlyTheHeaderHasNoWorkouts() throws IOException {
        assertTrue(read("Date,Exercise,Reps,Weight\n").isEmpty());
    }

    @Test
    void semicolonsWorkAsTheSeparator() throws IOException {
        List<WorkoutLog> logs = read("Date;Exercise;Reps;Weight\n2026-11-02;Dumbbell Row;10;22.5\n");

        assertEquals("Dumbbell Row 10 22.5", describe(logs.get(0).getSets().get(0)));
    }

    @Test
    void aQuoteMarkInsideAQuotedCellIsKept() throws IOException {
        List<WorkoutLog> logs = read("Date,Exercise,Reps,Weight\n2026-11-02,\"Curl \"\"Hammer\"\"\",10,12\n");

        assertEquals("Curl \"Hammer\"", logs.get(0).getSets().get(0).getExerciseName());
    }

    @Test
    void blankLinesAreSkippedWithoutANote() throws IOException {
        DataStore store = new DataStore(folder.toString());
        List<WorkoutLog> logs = store.readCsv(write("Date,Exercise,Reps,Weight\n2026-11-02,Push Up,10,0\n\n2026-11-02,Push Up,8,0\n"));

        assertEquals(2, logs.get(0).getSets().size());
        assertEquals(1, store.getImportNotes().size(), "only the note about the file type");
    }

    @Test
    void aRowWithNoExerciseIsSkippedWithANote() throws IOException {
        DataStore store = new DataStore(folder.toString());
        store.readCsv(write("Date,Exercise,Reps,Weight\n2026-11-02,,10,0\n"));

        assertTrue(store.getImportNotes().contains("Line 2 was skipped: there is no exercise."));
    }

    @Test
    void aRowWithMissingCellsIsSkippedWithANote() throws IOException {
        DataStore store = new DataStore(folder.toString());
        List<WorkoutLog> logs = store.readCsv(write("Date,Exercise,Reps,Weight\n2026-11-02,Push Up\n"));

        assertTrue(logs.isEmpty());
        assertTrue(store.getImportNotes().contains("Line 2 was skipped: a number could not be read."));
    }

    @Test
    void unrealisticRepsAreSkippedWithANote() throws IOException {
        DataStore store = new DataStore(folder.toString());
        List<WorkoutLog> logs = store.readCsv(write("Date,Exercise,Reps,Weight\n2026-11-02,Push Up,150,0\n"));

        assertTrue(logs.isEmpty());
        assertTrue(store.getImportNotes().contains("Line 2 was skipped: reps must be between 0 and 100."));
    }

    @Test
    void anEmptyWeightMeansBodyweight() throws IOException {
        assertEquals(0.0, read("Date,Exercise,Reps,Weight\n2026-11-02,Push Up,10,\n").get(0).getSets().get(0).getWeightKg());
    }

    @Test
    void aDifficultyThatIsNotANumberBecomesSeven() throws IOException {
        assertEquals(7, firstDifficulty("hard"));
    }

    @Test
    void aDifficultyOutsideOneToTenBecomesSeven() throws IOException {
        assertEquals(7, firstDifficulty("11"));
        assertEquals(7, firstDifficulty("0"));
    }

    @Test
    void theDifficultiesOneAndTenAreKept() throws IOException {
        assertEquals(1, firstDifficulty("1"));
        assertEquals(10, firstDifficulty("10"));
    }

    @Test
    void aDecimalDifficultyIsRounded() throws IOException {
        assertEquals(9, firstDifficulty("8.5"));
    }

    @Test
    void theRowsOfOneDateAreJoinedEvenWhenTheyAreApart() throws IOException {
        List<WorkoutLog> logs = read("Date,Exercise,Reps,Weight\n2026-11-02,Push Up,10,0\n2026-11-03,Plank,1,0\n"
                + "2026-11-02,Push Up,8,0\n");

        assertEquals(2, logs.size());
        assertEquals(2, logs.get(0).getSets().size(), "both push up rows are on 2026-11-02");
    }

    // the difficulty of the first set in a file whose only row has this RPE
    private int firstDifficulty(String rpe) throws IOException {
        return read("Date,Exercise,Reps,Weight,RPE\n2026-11-02,Push Up,10,0," + rpe + "\n").get(0).getSets().get(0).getDifficulty();
    }

    private List<WorkoutLog> read(String text) throws IOException {
        return new DataStore(folder.toString()).readCsv(write(text));
    }

    private String write(String text) throws IOException {
        Path csv = folder.resolve("history.csv");
        Files.writeString(csv, text);
        return csv.toString();
    }

    private static String describe(SetLog set) {
        return set.getExerciseName() + " " + set.getReps() + " " + set.getWeightKg();
    }
}
