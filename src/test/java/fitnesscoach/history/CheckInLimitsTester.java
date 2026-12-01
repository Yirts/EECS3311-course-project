package fitnesscoach.history;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Stage 3: the edges of the daily check-in sliders and the set log numbers (F05, F07). */
class CheckInLimitsTester {

    @ParameterizedTest(name = "energy {0}, stress {1}, soreness {2} is allowed")
    @CsvSource({"1, 1, 1", "5, 5, 5", "1, 5, 3", "5, 1, 3"})
    void sliderAnswersFromOneToFiveAreAllowed(int energy, int stress, int soreness) {
        assertDoesNotThrow(() -> new CheckIn(LocalDate.now(), 7, energy, stress, soreness, ""));
    }

    @ParameterizedTest(name = "energy {0}, stress {1}, soreness {2} is refused")
    @CsvSource({"0, 3, 3", "6, 3, 3", "3, 0, 3", "3, 6, 3", "3, 3, 0", "3, 3, 6"})
    void sliderAnswersOutsideOneToFiveAreRefused(int energy, int stress, int soreness) {
        assertThrows(IllegalArgumentException.class, () -> new CheckIn(LocalDate.now(), 7, energy, stress, soreness, ""));
    }

    @Test
    void zeroAndTwentyFourHoursOfSleepAreAllowed() {
        assertDoesNotThrow(() -> new CheckIn(LocalDate.now(), 0, 3, 3, 3, ""));
        assertDoesNotThrow(() -> new CheckIn(LocalDate.now(), 24, 3, 3, 3, ""));
    }

    @Test
    void theScoreIsTheSameForEightAndTwelveHoursOfSleep() {
        int eightHours = new CheckIn(LocalDate.now(), 8, 3, 3, 3, "").calculateScore();
        int twelveHours = new CheckIn(LocalDate.now(), 12, 3, 3, 3, "").calculateScore();

        assertEquals(eightHours, twelveHours);
    }

    @Test
    void theScoreCanLandExactlyOnTheLimitsOfANormalDay() {
        // a normal day scores from 55 to 85 (CheckIn.LOW_SCORE and HIGH_SCORE)
        assertEquals(CheckIn.LOW_SCORE, new CheckIn(LocalDate.now(), 5.6, 3, 3, 3, "").calculateScore());
        assertEquals(CheckIn.HIGH_SCORE, new CheckIn(LocalDate.now(), 7.2, 5, 2, 2, "").calculateScore());
    }

    @ParameterizedTest(name = "{0} reps, {1} kg, difficulty {2} is allowed")
    @CsvSource({"0, 0, 1", "100, 500, 10"})
    void setsAtTheEdgesOfTheLimitsAreAllowed(int reps, double weightKg, int difficulty) {
        assertDoesNotThrow(() -> new SetLog("Push Up", reps, weightKg, difficulty));
    }

    @ParameterizedTest(name = "{0} reps, {1} kg, difficulty {2} is refused")
    @CsvSource({"-1, 20, 5", "101, 20, 5", "10, -0.5, 5", "10, 500.5, 5", "10, 20, 0", "10, 20, 11"})
    void setsPastTheLimitsAreRefused(int reps, double weightKg, int difficulty) {
        assertThrows(IllegalArgumentException.class, () -> new SetLog("Push Up", reps, weightKg, difficulty));
    }
}
