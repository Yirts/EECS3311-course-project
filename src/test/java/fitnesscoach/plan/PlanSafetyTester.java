package fitnesscoach.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import fitnesscoach.data.UserProfile;

/** Stage 3: more edges of the safety check (UC13) with real exercises from the library. */
class PlanSafetyTester {
    private final LocalDate monday = LocalDate.of(2026, 11, 2);

    @Test
    void setsForOneMuscleAddUpOverTwoExercises() {
        WorkoutPlan plan = planOn(monday, planned("Dumbbell Bench Press", 6), planned("Dumbbell Fly", 5));

        List<String> problems = plan.checkSafety(profile());

        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("11 sets for chest is too many"));
    }

    @Test
    void tenSetsForOneMuscleOverTwoExercisesIsAllowed() {
        WorkoutPlan plan = planOn(monday, planned("Dumbbell Bench Press", 5), planned("Dumbbell Fly", 5));

        assertTrue(plan.checkSafety(profile()).isEmpty());
    }

    @Test
    void onlyTheMainMuscleOfAnExerciseIsCounted() {
        // Push Up works chest, triceps and shoulders, but only its chest sets count
        WorkoutPlan plan = planOn(monday, planned("Push Up", 6), planned("Overhead Tricep Extension", 6));

        assertTrue(plan.checkSafety(profile()).isEmpty());
    }

    @Test
    void setsOnDifferentDaysDoNotAddUp() {
        WorkoutPlan plan = planOn(monday, planned("Dumbbell Bench Press", 8));
        WorkoutDay tuesday = new WorkoutDay(monday.plusDays(1), "Chest again");
        tuesday.getExercises().add(planned("Dumbbell Fly", 8));
        plan.getDays().add(tuesday);
        UserProfile profile = profile();
        profile.getAvailableDays().clear(); // any day

        assertTrue(plan.checkSafety(profile).isEmpty());
    }

    @Test
    void theEquipmentCheckIgnoresUpperCase() {
        WorkoutPlan plan = planOn(monday, planned("Dumbbell Fly", 3));
        UserProfile profile = new UserProfile(25, 180, 80, "beginner");
        profile.getEquipment().add("Dumbbell");

        assertTrue(plan.checkSafety(profile).isEmpty());
    }

    @Test
    void anAvoidedMuscleIsFoundAmongTheOtherMusclesToo() {
        // Push Up's second muscle is triceps
        WorkoutPlan plan = planOn(monday, planned("Push Up", 3));
        UserProfile profile = profile();
        profile.addBoundary("avoid: triceps");

        assertEquals(1, plan.checkSafety(profile).size());
    }

    @Test
    void aPlanWithNoDaysHasNoProblems() {
        assertTrue(new WorkoutPlan(monday).checkSafety(profile()).isEmpty());
    }

    // a beginner with dumbbells who can train on mondays
    private UserProfile profile() {
        UserProfile profile = new UserProfile(25, 180, 80, "beginner");
        profile.addBoundary("equipment: dumbbells");
        profile.addBoundary("days: monday");
        return profile;
    }

    private PlannedExercise planned(String exerciseName, int sets) {
        return new PlannedExercise(ExerciseLibrary.getInstance().findExercise(exerciseName), sets, 10, 0);
    }

    private WorkoutPlan planOn(LocalDate date, PlannedExercise... exercises) {
        WorkoutPlan plan = new WorkoutPlan(date);
        WorkoutDay day = new WorkoutDay(date, "Workout");
        day.getExercises().addAll(List.of(exercises));
        plan.getDays().add(day);
        return plan;
    }
}
