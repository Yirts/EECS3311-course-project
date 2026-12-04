package fitnesscoach.ai;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import fitnesscoach.data.UserProfile;
import fitnesscoach.history.CheckIn;
import fitnesscoach.history.SetLog;
import fitnesscoach.history.WorkoutHistory;
import fitnesscoach.history.WorkoutLog;
import fitnesscoach.plan.Exercise;
import fitnesscoach.plan.ExerciseLibrary;
import fitnesscoach.plan.PlannedExercise;
import fitnesscoach.plan.WorkoutDay;
import fitnesscoach.plan.WorkoutPlan;
import fitnesscoach.eval.EvalTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;

public class FitnessAgent
{
	private static final int MAX_STEPS = 6;
	private static final int MAX_MEMORY = 50;
	private static final String TOOL_INSTRUCTIONS =
			"You are the AI coach inside a fitness app called AI Fitness Plan Coach.\n"
			+ "You can use these tools to look things up:\n"
			+ "- search: finds exercises in the app's exercise library. Input: a muscle | the equipment the user has, separated by commas.\n"
			+ "  Example: TOOL search: chest | dumbbell, bench\n"
			+ "  Muscles: back, biceps, calves, chest, core, glutes, hamstrings, quads, shoulders, triceps.\n"
			+ "  Equipment: band, barbell, cable, dumbbell, kettlebell, machine, pull-up bar (bodyweight exercises are always included).\n"
			+ "- history: the user's workouts and daily check-ins from the last few days. Input: the number of days.\n"
			+ "  Example: TOOL history: 14\n"
			+ "- remember: saves something important about the user for next time. Input: the fact.\n"
			+ "  Example: TOOL remember: the user prefers morning workouts\n"
			+ "To use a tool, reply with only one line that starts with TOOL, like the examples. You will get the result and can use another tool.\n"
			+ "Always use the history tool before you answer a question about the user's workouts, progress or check-ins. "
			+ "Never say there is no data before you have looked with the history tool.\n"
			+ "When you have what you need, reply with your final answer and do not write TOOL.\n";

    // the kinds of boundaries the AI can write, like "avoid: quads" (F01)
    private static final String[] BOUNDARY_KINDS = {"goal", "days", "minutes", "equipment", "avoid", "allergy", "note", "question", "doctor"};
    private static final String BOUNDARY_FORMAT =
            "Turn the user's notes into a list of boundaries that every workout plan must follow.\n"
            + "Write one boundary per line, and start each line with one of these kinds:\n"
            + "goal: the user's goal, for example build muscle, lose weight or get stronger\n"
            + "days: the days the user can work out, as full day names, for example monday, wednesday, friday\n"
            + "minutes: how long one workout can be, as a number of minutes\n"
            + "equipment: the equipment the user has, from this list: band, barbell, cable, dumbbell, kettlebell, machine, pull-up bar\n"
            + "avoid: a muscle or an exercise the user must not train because of an injury, one per line. "
            + "Use the muscle names from the search tool, for example a knee injury means avoid: quads\n"
            + "allergy: a food the user is allergic to, one per line\n"
            + "note: anything else the planner should know\n"
            + "question: a follow-up question when something important is unclear, for example how serious an injury is\n"
            + "doctor: a short warning to see a doctor before starting, only if the notes mention a serious medical problem\n"
            + "Only write lines like these, with nothing before or after them.\n";

    // how the AI writes a plan (F02, F03). The same format is used to show the AI the current plan
    private static final String PLAN_FORMAT =
            "Write the workouts in exactly this format, with nothing before or after them:\n"
            + "DAY <day>: <a short name for the workout>\n"
            + "<exercise name> | <sets> | <reps> | <weight in kg, 0 for bodyweight>\n"
            + "For example:\n"
            + "DAY monday: Upper body\n"
            + "Dumbbell Bench Press | 3 | 10 | 12\n"
            + "Push Up | 3 | 12 | 0\n"
            + "Use the exercise names exactly as the search tool writes them. "
            + "Each set takes about 3 minutes, and one muscle can have at most 10 sets in a workout.\n";

    // check-in comments with these words get a lighter workout and a doctor recommendation instead of the AI (UC07 3b)
    private static final String[] SERIOUS_WORDS = {"chest pain", "sharp pain", "dizzy", "faint", "short of breath", "can't breathe",
            "cannot breathe", "heart"};

    // the calculator tool, described in the prompts that can use it (F09, F10)
    private static final String CALCULATOR_TOOL =
            "- calculator: \"TOOL calculator: targets\" gives the user's daily calorie and macro targets, "
            + "and \"TOOL calculator: <number> + <number> - <number>\" adds up or takes away numbers, like the calories "
            + "of a few meals.\n";

    // the fixed allergy check also looks for the foods that belong to these common allergies (F10)
    private static final String[][] ALLERGY_FOODS = {
            {"dairy", "milk", "cheese", "yogurt", "cream", "butter", "whey"},
            {"lactose", "milk", "cheese", "yogurt", "cream"},
            {"gluten", "wheat", "bread", "pasta", "flour", "barley", "couscous", "tortilla"},
            {"shellfish", "shrimp", "prawn", "crab", "lobster", "mussel", "clam", "oyster", "scallop"},
            {"fish", "salmon", "tuna", "cod", "tilapia", "sardine", "trout"},
            {"nut", "almond", "walnut", "cashew", "pecan", "hazelnut", "pistachio", "peanut"},
            {"egg", "omelette", "mayonnaise"},
            {"soy", "tofu", "edamame", "tempeh"}};

    // the starter plan trains these muscles, in this order, until the workout is full
    private static final String[] STARTER_MUSCLES = {"quads", "chest", "back", "shoulders", "core", "hamstrings", "glutes", "biceps", "triceps", "calves"};

	private AIModel mainModel;
	private AIModel backupModel;
	private WorkoutHistory history;
	private List<String> memory;
    private final List<String> recentCoachAnswers = new ArrayList<>();
    private static final int MAX_RECENT_COACH_ANSWERS = 4;
    private static final int MAX_COACH_ANSWER_CHARS = 500;
    private UserProfile profile; // the profile the calculator tool uses, set by answerQuestion() and createMealIdeas()


	public FitnessAgent(AIModel mainModel, AIModel backupModel, WorkoutHistory history)
	{
		this.mainModel = mainModel;
		this.backupModel = backupModel;
		this.history = history;
		this.memory = new ArrayList<>();
	}


    /** F01: asks the AI to turn the user's notes into boundaries like "avoid: quads". Returns null when no AI model can be reached. */
    public List<String> readBoundaries(UserProfile profile, String notes) {
        String prompt = "A user is setting up their profile: " + profile.getAge() + " years old, " + profile.getHeightCm() + " cm, "
                + profile.getWeightKg() + " kg, " + profile.getExperience() + " at working out.\n"
                + "Their notes for the workout planner:\n" + notes + "\n\n" + BOUNDARY_FORMAT;

        String reply = runAgentLoop(prompt);
        if (reply == null) {
            return null;
        }

        // keep only the lines that start with a boundary kind
        ArrayList<String> boundaries = new ArrayList<>();
        for (String line : reply.split("\n")) {
            line = cleanLine(line);
            for (String kind : BOUNDARY_KINDS) {
                if (line.toLowerCase().startsWith(kind + ":")) {
                    String value = line.substring(kind.length() + 1).trim();
                    if (kind.equals("avoid") || kind.equals("allergy")) {
                        // the safety check and the allergy check need one thing in each boundary
                        for (String part : value.split(",")) {
                            if (!part.isBlank()) {
                                boundaries.add(kind + ": " + part.trim());
                            }
                        }
                    } else if (!value.isEmpty()) {
                        boundaries.add(kind + ": " + value);
                    }
                }
            }
        }
        return boundaries;
    }

    /**
     * F02: asks the AI for one week of workouts and repeats it for the number of weeks.
     * When no AI model can be reached, or its answer has no workouts in it, a simple starter week is used instead (UC02 4a).
     */
    public WorkoutPlan buildPlan(UserProfile profile, int weeks) {
        String prompt = "Make a workout plan for this user.\n" + describeProfile(profile)
                + "Plan one week of workouts. The app repeats your week for all " + weeks + " weeks "
                + "and raises the weights as the user gets stronger.\n"
                + "Use the search tool to find exercises for the user's equipment, and the history tool to see their past workouts. "
                + "Only plan workouts on the user's free days, and follow every boundary. "
                + "Give each workout 4 to 6 exercises that fit in the user's time.\n"
                + PLAN_FORMAT;

        LocalDate start = LocalDate.now();
        LocalDate end = start.plusDays(weeks * 7L - 1);
        WorkoutPlan plan = new WorkoutPlan(start);

        String reply = runAgentLoop(prompt);
        if (reply != null) {
            applyDays(plan, reply, start, end);
        }
        if (plan.getDays().isEmpty()) {
            applyDays(plan, writeStarterWeek(profile), start, end);
        }
        return plan;
    }

    /**
     * F02 and F03: asks the AI to change the plan, for a request from the user or for problems found by the safety check.
     * Returns a changed copy, so the old plan stays the same for undo, or null when no AI model can be reached.
     */
    public WorkoutPlan changePlan(WorkoutPlan plan, UserProfile profile, String request) {
        String prompt = "Here is the user's workout plan from today on:\n" + describePlan(plan) + "\n"
                + describeProfile(profile)
                + "Change the plan for this request:\n" + request + "\n"
                + "Only write the days that change. \"DAY YYYY-MM-DD: ...\" changes one date, "
                + "and \"DAY monday: ...\" changes every monday in the plan. "
                + "To remove a workout, name it rest and write no exercises under it, like \"DAY 2026-11-03: rest\". "
                + "If the change is only for a while, like next week, only change those dates, so the plan goes back to normal after. "
                + "If the request is not safe, make the closest safe change instead. "
                + "Put the reason for each change in the workout name, for example \"DAY tuesday: Upper body (30 minutes, as you asked)\".\n"
                + PLAN_FORMAT;

        String reply = runAgentLoop(prompt);
        if (reply == null) {
            return null;
        }

        WorkoutPlan changed = plan.copy();
        LocalDate from = LocalDate.now(); // days that already happened are never changed
        if (plan.getStartDate().isAfter(from)) {
            from = plan.getStartDate();
        }
        applyDays(changed, reply, from, findEnd(plan));
        return changed;
    }

    /**
     * F04: finds library exercises that could replace this one, then asks the AI to pick the best 3 for the reason,
     * each with a short explanation, like "Goblet Squat: easier on the lower back".
     * When no AI model can be reached, the options are only the exercise names (UC04 3a).
     */
    public List<String> pickSwapOptions(PlannedExercise exercise, String reason, UserProfile profile) {
        ArrayList<String> options = new ArrayList<>();
        List<Exercise> matches = findSwapMatches(exercise.getExercise(), profile);
        if (matches.isEmpty()) {
            return options;
        }

        String matchList = "";
        for (Exercise match : matches) {
            matchList += "- " + match.getName() + " (works " + String.join(", ", match.getMuscles()) + ", needs " + match.getEquipment() + ")\n";
        }
        String prompt = "The user wants to replace " + exercise.getExercise().getName() + " in their plan because: " + reason + "\n"
                + "These exercises from the library work the same muscles and fit the user's equipment:\n" + matchList + "\n"
                + describeProfile(profile)
                + "Pick the 3 best replacements for the user's reason, best first, and say in one short sentence why each one fits.\n"
                + "Write exactly 3 lines in this format, with nothing before or after them:\n"
                + "<exercise name from the list> | <why it is a good replacement>\n";

        String reply = runAgentLoop(prompt);
        if (reply != null) {
            for (String line : reply.split("\n")) {
                line = cleanLine(line);
                if (line.contains("|")) {
                    String name = line.substring(0, line.indexOf("|")).trim();
                    String why = line.substring(line.indexOf("|") + 1).trim();
                    for (Exercise match : matches) {
                        // only exercises from the list, so the AI can not make one up
                        if (options.size() < 3 && match.getName().equalsIgnoreCase(name) && !hasOption(options, match.getName())) {
                            if (why.isEmpty()) {
                                options.add(match.getName());
                            } else {
                                options.add(match.getName() + ": " + why);
                            }
                        }
                    }
                }
            }
        }

        // no AI, or it picked fewer than 3, so fill up with the first matches, without an explanation
        for (Exercise match : matches) {
            if (options.size() < 3 && !hasOption(options, match.getName())) {
                options.add(match.getName());
            }
        }
        return options;
    }

    /**
     * F06: asks the AI what to do with an exercise whose weight has not gone up for a few workouts in a row:
     * keep the weight, deload (a lower weight for a while) or change to a similar exercise. Returns the planned exercise
     * to use from now on, with the reason in its note. Returns null when no AI model can be reached or its answer
     * can't be read, so the exercise waits until the next workout (UC06 3a).
     */
    public PlannedExercise analyzeStuckExercise(PlannedExercise exercise, UserProfile profile) {
        List<Exercise> matches = findSwapMatches(exercise.getExercise(), profile);
        ArrayList<String> matchNames = new ArrayList<>();
        for (Exercise match : matches) {
            matchNames.add(match.getName());
        }

        String prompt = "The weight for " + exercise.getExercise().getName() + " has not gone up for " + exercise.getStuckCount()
                + " workouts in a row. The plan has " + exercise.getSets() + " sets of " + exercise.getReps() + " reps at "
                + exercise.getWeightKg() + " kg.\n" + describeProfile(profile)
                + "Use the history tool to look at the user's recent workouts and check-ins. Then choose one of these:\n"
                + "KEEP | <reason>   keeps the same weight for now\n"
                + "DELOAD | <lower weight in kg> | <reason>   lowers the weight for a while so the body can recover\n";
        if (!matchNames.isEmpty()) {
            prompt += "CHANGE | <exercise name> | <starting weight in kg> | <reason>   switches to one of these exercises: "
                    + String.join(", ", matchNames) + "\n";
        }
        prompt += "Reply with exactly one line in one of these formats, with a short reason.\n";

        String reply = runAgentLoop(prompt);
        if (reply == null) {
            return null;
        }

        for (String line : reply.split("\n")) {
            String[] parts = cleanLine(line).split("\\|");
            String choice = parts[0].trim().toUpperCase();
            String reason = parts[parts.length - 1].trim();
            if (choice.equals("KEEP")) {
                return decision(exercise, exercise.getExercise(), exercise.getWeightKg(), "kept the weight: " + reason);
            }
            if (choice.equals("DELOAD") && parts.length >= 3) {
                double weightKg = readNumber(parts[1]);
                if (weightKg < 0 || weightKg >= exercise.getWeightKg()) {
                    weightKg = Math.round(exercise.getWeightKg() * 0.9 * 2) / 2.0; // 10% lighter, to the nearest 0.5 kg
                }
                return decision(exercise, exercise.getExercise(), weightKg, "deload: " + reason);
            }
            if (choice.equals("CHANGE") && parts.length >= 4) {
                for (Exercise match : matches) {
                    // only an exercise from the list, so it fits the user's equipment and injuries
                    if (match.getName().equalsIgnoreCase(parts[1].trim())) {
                        double weightKg = readNumber(parts[2]);
                        if (weightKg < 0) {
                            weightKg = match.getStartingWeight();
                        }
                        return decision(exercise, match, weightKg, "instead of " + exercise.getExercise().getName() + ": " + reason);
                    }
                }
            }
        }
        return null;
    }

    /**
     * F07: changes today's workout for how the user feels. The AI makes it easier, or a little harder, by changing the sets
     * and reps, with the reason in the workout name. The weights stay the same, so the weight progression is not thrown off.
     * Serious comments (UC07 3b) or no AI (UC07 4a) use a simple rule instead: a low score removes about a third of the sets.
     */
    public WorkoutDay adjustIntensity(WorkoutDay day, CheckIn checkIn) {
        if (soundsSerious(checkIn.getComments())) {
            return easierDay(day, "please see a doctor about how you feel before training hard, so today is lighter");
        }

        int score = checkIn.calculateScore();
        String comments = "none";
        if (checkIn.getComments() != null && !checkIn.getComments().isBlank()) {
            comments = checkIn.getComments();
        }
        String recentScores = "";
        for (CheckIn recent : history.getRecentCheckIns(7)) {
            recentScores += recent.getDate() + ": " + recent.calculateScore() + "  ";
        }
        String prompt = "Today's workout:\n" + describeDay(day)
                + "The user's daily check-in: " + checkIn.getSleepHours() + " hours of sleep, energy " + checkIn.getEnergy()
                + " of 5, stress " + checkIn.getStress() + " of 5, soreness " + checkIn.getSoreness() + " of 5. Comments: " + comments + "\n"
                + "That is a score of " + score + " out of 100, and a normal day is " + CheckIn.LOW_SCORE + " to " + CheckIn.HIGH_SCORE + ".\n"
                + "Check-in scores from the last week: " + recentScores + "\n"
                + "Make today's workout easier if the user feels bad, or a little harder if they feel great, by changing only the sets and reps. "
                + "Keep the same exercises and weights, and do not remove the workout. "
                + "If the scores have been low for several days in a row, suggest a lighter week. "
                + "Put the reason in the workout name, for example \"DAY " + day.getDate() + ": Upper body, lighter (you slept badly)\".\n"
                + PLAN_FORMAT;

        String reply = runAgentLoop(prompt);
        if (reply == null) {
            if (score < CheckIn.LOW_SCORE) {
                return easierDay(day, "lighter today because your check-in score is low");
            }
            return day.copy(day.getDate()); // never harder without the AI
        }

        WorkoutPlan today = new WorkoutPlan(day.getDate());
        today.getDays().add(day.copy(day.getDate()));
        applyDays(today, reply, day.getDate(), day.getDate());
        if (today.getDays().isEmpty()) {
            return day.copy(day.getDate()); // the AI removed the workout, which it was told not to do
        }

        WorkoutDay adjusted = today.getDays().get(0);
        for (PlannedExercise planned : adjusted.getExercises()) {
            for (PlannedExercise original : day.getExercises()) {
                if (original.getExercise().getName().equalsIgnoreCase(planned.getExercise().getName())) {
                    planned.setWeightKg(original.getWeightKg());
                }
            }
        }
        return adjusted;
    }


    /** F09: answers a question without the profile and the plan. */
    public String answerQuestion(String question) {
        return answerQuestion(question, null, null);
    }

    /**
     * F09: answers a question as a coach, using the tools for the user's own data. The profile and the next 7 days
     * of the plan are in the prompt, so the coach can explain the plan. The question is remembered for next time.
     */
    public String answerQuestion(String question, UserProfile profile, WorkoutPlan plan) {
        return answerQuestion(question, profile, plan, "");
    }

    public String answerQuestion(String question, UserProfile profile, WorkoutPlan plan, String instructions) {
        this.profile = profile; // for the calculator tool
        String about = "";
        if (profile != null) {
            about += describeProfile(profile);
        }
        if (plan != null) {
            about += "The user's plan for the next 7 days:\n" + describeNextWeek(plan);
        }

        String conversationContext = "";
        if (!recentCoachAnswers.isEmpty()) {
            conversationContext = "Recent answers you gave in this conversation (context, not user facts):\n";
            for (String answer : recentCoachAnswers) conversationContext += "- " + answer + "\n";
        }

        String prompt = (instructions == null || instructions.isBlank() ? "" : instructions + "\n\n") + about + conversationContext + "You also have this tool:\n" + CALCULATOR_TOOL + "\n"
                + "The user asks: " + question + "\n"
                + "Answer as a friendly fitness coach, using the user's own data from the tools when it helps. "
                + "Say where your information came from, for example \"from your workouts on 2026-10-20\". "
                + "Only give general fitness advice and tell the user to see a doctor about anything medical. "
                + "If the question is not about fitness, politely bring the talk back to fitness. "
                + "If the answer is not in the user's data, say so instead of guessing.";

        String answer = runAgentLoop(prompt);
        if (answer == null) {
            return "The coach is offline right now. Check your internet connection or start the local Llama model.";
        }
        remember("The user asked: " + question); // so the coach remembers the conversation next time

        // the local Llama model sometimes leaves a tool request in its final answer, which the user should not see
        String cleaned = "";
        for (String line : answer.split("\n")) {
            if (!line.trim().startsWith("TOOL")) {
                cleaned += line + "\n";
            }
        }
        cleaned = cleaned.trim();
        rememberCoachAnswer(cleaned);
        return cleaned;
    }

    /**
     * F10: asks the AI for 3 meal ideas that fit the user's targets and food preferences, like
     * "Chicken rice bowl: chicken, rice, broccoli (about 650 calories, 45 g protein)". A fixed allergy check removes
     * any idea with one of the user's allergies, and the AI is asked once more to replace it (UC10 5a).
     * The preferences are remembered. Returns null when no AI model can be reached (UC10 4a).
     */
    public List<String> createMealIdeas(UserProfile profile, String preferences) {
        this.profile = profile; // for the calculator tool
        ArrayList<String> allergies = new ArrayList<>();
        for (String boundary : profile.getBoundaries()) {
            if (boundary.toLowerCase().startsWith("allergy:")) {
                allergies.add(boundary.substring(8).trim().toLowerCase());
            }
        }
        if (!preferences.isBlank()) {
            remember("Food preferences: " + preferences.replace("\n", "; "));
        }

        String allergyText = "nothing";
        if (!allergies.isEmpty()) {
            allergyText = String.join(", ", allergies);
        }
        String prompt = "Suggest 3 meal ideas for this user.\n" + describeProfile(profile)
                + "Their food preferences: " + preferences.replace("\n", "; ") + "\n"
                + "They are allergic to: " + allergyText + ". Never use these foods.\n"
                + "You also have this tool:\n" + CALCULATOR_TOOL
                + "Use the calculator to get the user's daily targets. Each meal should be about a third of the daily calories, with plenty of protein.\n"
                + "Write exactly 3 lines in this format, with nothing before or after them:\n"
                + "<meal name> | <main ingredients> | <calories> | <grams of protein>\n";

        ArrayList<String> ideas = new ArrayList<>();
        for (int round = 0; round < 2 && ideas.size() < 3; round++) {
            String reply = runAgentLoop(prompt);
            if (reply == null) {
                if (round == 0) {
                    return null;
                }
                return ideas;
            }

            ArrayList<String> removed = new ArrayList<>();
            for (String line : reply.split("\n")) {
                String idea = readMealIdea(cleanLine(line));
                if (idea != null && hasAllergy(idea, allergies)) {
                    removed.add(idea);
                } else if (idea != null && ideas.size() < 3 && !ideas.contains(idea)) {
                    ideas.add(idea);
                }
            }
            // ask again for the ideas that are missing, saying which ones broke an allergy
            prompt += "\n\nThese ideas were removed because they have a food the user is allergic to: " + String.join("; ", removed)
                    + "\nWrite " + (3 - ideas.size()) + " new ideas in the same format, different from: " + String.join("; ", ideas) + "\n";
        }
        return ideas;
    }

    /**
     * F11: a report on this week, Monday to Sunday. Code works out the numbers, and the AI writes a short review and up to
     * 3 suggestions for next week, each written as a plan change that requestChange() from F03 can apply. With no AI the
     * report only has the numbers (UC11 4a). The suggestions are remembered, so next week's report can look back at them.
     */
    public String writeWeeklyReport(UserProfile profile, WorkoutPlan plan) {
        this.profile = profile; // for the calculator tool
        LocalDate monday = LocalDate.now().with(DayOfWeek.MONDAY);
        LocalDate sunday = monday.plusDays(6);
        String report = "Weekly report for " + monday + " to " + sunday;
        if (LocalDate.now().isBefore(sunday)) {
            report += " (a partial week, up to today " + LocalDate.now() + ")"; // UC11 1a
        }
        String numbers = weekNumbers(plan, monday, sunday);
        report += "\n\n" + numbers;

        String nextWeek = "(there is no plan)\n";
        if (plan != null) {
            nextWeek = "";
            for (WorkoutDay day : plan.getDays()) {
                if (day.getDate().isAfter(sunday) && !day.getDate().isAfter(sunday.plusDays(7))) {
                    nextWeek += describeDay(day);
                }
            }
            if (nextWeek.isEmpty()) {
                nextWeek = "(no workouts are planned next week)\n";
            }
        }
        String about = "";
        if (profile != null) {
            about = describeProfile(profile);
        }

        String prompt = about + "This week's numbers:\n" + numbers + "\n"
                + "The user's plan for next week:\n" + nextWeek + "\n"
                + "Use the history tool to look at this week's workouts and check-ins. Compare them with the user's goal "
                + "and with any earlier suggestions you remember. If there were no workouts this week, focus on getting back "
                + "on track, for example with shorter workouts.\n"
                + "Write a short review of the week and at most 3 suggestions for next week, in exactly this format:\n"
                + "REVIEW: <3 to 5 sentences>\n"
                + "SUGGESTION: <one change to next week's plan, written the way the user would ask for it, with the day or the exercise in it>\n"
                + "Only suggest changes that would really help. If nothing needs to change, write no SUGGESTION lines.\n";

        String reply = runAgentLoop(prompt);
        if (reply == null) {
            return report + "\nThe AI is offline, so this report only has the numbers.\n";
        }

        String review = "";
        ArrayList<String> suggestions = new ArrayList<>();
        for (String line : reply.split("\n")) {
            line = cleanLine(line);
            if (line.toUpperCase().startsWith("SUGGESTION:")) {
                String suggestion = line.substring(11).trim();
                if (suggestions.size() < 3 && !suggestion.isEmpty()) {
                    suggestions.add(suggestion);
                }
            } else if (line.toUpperCase().startsWith("REVIEW:")) {
                review += line.substring(7).trim() + " ";
            } else if (!line.isEmpty() && !line.startsWith("TOOL")) {
                review += line + " "; // the review can go on over more lines
            }
        }

        report += "\nReview:\n" + review.trim() + "\n";
        if (suggestions.isEmpty()) {
            report += "\nNo changes are needed for next week.\n";
        } else {
            report += "\nSuggestions for next week:\n";
            for (int i = 0; i < suggestions.size(); i++) {
                report += (i + 1) + ". " + suggestions.get(i) + "\n";
            }
            remember("Suggestions on " + LocalDate.now() + ": " + String.join("; ", suggestions));
        }
        return report;
    }


	public List<String> getMemory()
	{
		return memory;
	}


	public void setMemory(List<String> memory)
	{
		this.memory = memory;
	}


	private String runAgentLoop(String prompt)
	{
		String memoryText = "";
		if (!memory.isEmpty())
		{
			memoryText = "What you remember about the user:\n";
			for (String fact : memory)
			{
				memoryText += "- " + fact + "\n";
			}
		}
		String dayName = LocalDate.now().getDayOfWeek().toString();
		dayName = dayName.charAt(0) + dayName.substring(1).toLowerCase(); //WEDNESDAY becomes Wednesday
		String conversation = TOOL_INSTRUCTIONS + "Today is " + dayName + " " + LocalDate.now() + ".\n\n" + memoryText + "\n" + prompt;

		for (int step = 0; step < MAX_STEPS; step++)
		{
            String reply = askModel(conversation);
            if (reply == null) {
                return null; // no model is available
            }
            reply = reply.replace("TOOL:", "TOOL "); // models sometimes write "TOOL: history: 14"

			//look for "TOOL name: input" anywhere, small models sometimes write it in the middle of a sentence
			String toolLine = null;
			int toolStart = reply.indexOf("TOOL ");
			if (toolStart != -1)
			{
				toolLine = reply.substring(toolStart);
				if (toolLine.contains("\n"))
				{
					toolLine = toolLine.substring(0, toolLine.indexOf("\n"));
				}
				if (toolLine.contains(")"))
				{
					toolLine = toolLine.substring(0, toolLine.indexOf(")")); //it was written inside brackets
				}
				toolLine = toolLine.trim();
				while (toolLine.endsWith(".") || toolLine.endsWith(","))
				{
					toolLine = toolLine.substring(0, toolLine.length() - 1);
				}
			}

			if (toolLine == null)
			{
				return reply; //no tool asked for, so this is the final answer
			}

			String toolName = toolLine.substring(5);
			String input = "";
			if (toolName.contains(":"))
			{
				input = toolName.substring(toolName.indexOf(":") + 1).trim();
				toolName = toolName.substring(0, toolName.indexOf(":"));
			}
			toolName = toolName.trim();

			Span toolSpan = EvalTelemetry.start("execute_tool " + toolName, SpanKind.INTERNAL);
			EvalTelemetry.operation(toolSpan, "execute_tool");
			if (toolSpan.isRecording()) { toolSpan.setAttribute("gen_ai.tool.name", toolName); toolSpan.setAttribute("gen_ai.tool.call.arguments", input); }
			String toolResult;
			try { toolResult = useTool(toolName, input); EvalTelemetry.toolResult(toolSpan, toolResult); EvalTelemetry.end(toolSpan, null, null); }
			catch (RuntimeException error) { EvalTelemetry.end(toolSpan, null, error); throw error; }
			conversation += "\n\nYou asked: " + toolLine + "\nTool result:\n" + toolResult
					+ "\nUse this result to answer the user, or use another tool if you need more.";
		}

		//too many tools in a row, so ask for the answer with what it has
		conversation += "\n\nYou can not use any more tools. Give your final answer now.";
        return askModel(conversation);
	}


    // sends the conversation to the main model, or to the backup model when the main one can't be reached or fails
    // while it answers (no internet, an error from the API, or Ollama stopped). Returns null when no model answers
    private String askModel(String conversation) {
        if (mainModel != null && mainModel.isAvailable()) {
            try {
                return mainModel.send(conversation).trim();
            } catch (RuntimeException error) {
                System.err.println("The main AI model failed, so the backup model is tried: " + error.getMessage());
            }
        }
        if (backupModel != null && backupModel.isAvailable()) {
            try {
                return backupModel.send(conversation).trim(); // claude can not be reached, so the local llama model is used
            } catch (RuntimeException error) {
                System.err.println("The backup AI model failed too: " + error.getMessage());
            }
        }
        return null;
    }


	private String useTool(String toolName, String input)
	{
        if (toolName.equalsIgnoreCase("calculator")) {
            return useCalculator(input); // F10
        }

		if (toolName.equalsIgnoreCase("search"))
		{
			String[] parts = input.split("\\|");
			String muscle = parts[0].trim();
			ArrayList<String> equipment = new ArrayList<>();
			if (parts.length > 1)
			{
				for (String item : parts[1].split(","))
				{
					if (!item.isBlank())
					{
						equipment.add(item.trim());
					}
				}
			}

			String ans = "";
			for (Exercise exercise : ExerciseLibrary.getInstance().search(muscle, equipment))
			{
				ans += exercise.getName() + " (works " + String.join(", ", exercise.getMuscles()) + ", needs " + exercise.getEquipment() + ")\n";
			}
			if (ans.isEmpty())
			{
				return "No exercises found for that muscle and equipment. The muscle has to be one of: back, biceps, calves, chest, core, glutes, hamstrings, quads, shoulders, triceps.";
			}
			return ans;
		}
		else if (toolName.equalsIgnoreCase("history"))
		{
			int days = 7;
			try
			{
				days = Integer.parseInt(input.trim());
			}
			catch(NumberFormatException error)
			{
				days = 7; //not a number so use one week
			}
            if (days < 1) {
                days = 7; // 0 or fewer days would show nothing, so use one week
            }

			String ans = "Workouts in the last " + days + " days:\n";
			List<WorkoutLog> logs = history.getRecentWorkouts(days);
			if (logs.isEmpty())
			{
				ans += "none\n";
			}
			for (WorkoutLog log : logs)
			{
				ans += log.getDate() + ": ";
				for (SetLog set : log.getSets())
				{
					ans += set.getExerciseName() + " " + set.getReps() + " x " + set.getWeightKg() + " kg (difficulty " + set.getDifficulty() + "), ";
				}
				ans += "total lifted " + log.getWeightLifted() + " kg\n";
			}

			ans += "Daily check-ins in the last " + days + " days:\n";
			List<CheckIn> checkIns = history.getRecentCheckIns(days);
			if (checkIns.isEmpty())
			{
				ans += "none\n";
			}
			for (CheckIn checkIn : checkIns)
			{
				ans += checkIn.getDate() + ": score " + checkIn.calculateScore() + " out of 100, comments: " + checkIn.getComments() + "\n";
			}
			return ans;
		}
		else if (toolName.equalsIgnoreCase("remember"))
		{
            if (input.isBlank()) {
                return "Nothing was saved, because there was no fact after \"TOOL remember:\".";
            }
            remember(input); // a fact is only saved once, and the oldest fact goes when the memory is full
			return "Saved.";
		}
		return "Unknown tool: " + toolName + ". The tools are search, history, remember and calculator.";
	}


    // the profile as text for the AI
    private String describeProfile(UserProfile profile) {
        String text = "The user: " + profile.getAge() + " years old, " + profile.getHeightCm() + " cm, "
                + profile.getWeightKg() + " kg, " + profile.getExperience() + ".\n";
        if (!profile.getGoal().isEmpty()) {
            text += "Goal: " + profile.getGoal() + "\n";
        }
        if (profile.getAvailableDays().isEmpty()) {
            text += "Free days: any day\n";
        } else {
            text += "Free days: " + String.join(", ", profile.getAvailableDays()) + "\n";
        }
        if (profile.getMinutesPerWorkout() > 0) {
            text += "Each workout can be at most " + profile.getMinutesPerWorkout() + " minutes, so at most "
                    + profile.getMinutesPerWorkout() / 3 + " sets.\n";
        }
        if (profile.getEquipment().isEmpty()) {
            text += "Equipment: none, so only bodyweight exercises\n";
        } else {
            text += "Equipment: " + String.join(", ", profile.getEquipment()) + "\n";
        }
        if (!profile.getBoundaries().isEmpty()) {
            text += "Boundaries:\n";
            for (String boundary : profile.getBoundaries()) {
                text += "- " + boundary + "\n";
            }
        }
        return text;
    }

    // the plan from today on, in the same format the AI writes
    private String describePlan(WorkoutPlan plan) {
        String text = "";
        for (WorkoutDay day : plan.getDays()) {
            if (!day.getDate().isBefore(LocalDate.now())) {
                text += describeDay(day);
            }
        }
        if (text.isEmpty()) {
            return "(no workouts planned from today on)\n";
        }
        return text;
    }

    // one day in the same format the AI writes
    private String describeDay(WorkoutDay day) {
        String text = "DAY " + day.getDate() + " " + day.getDate().getDayOfWeek().toString().toLowerCase() + ": " + day.getNote() + "\n";
        for (PlannedExercise planned : day.getExercises()) {
            text += planned.getExercise().getName() + " | " + planned.getSets() + " | " + planned.getReps() + " | " + planned.getWeightKg() + "\n";
        }
        return text;
    }

    // F07: the day with about a third of the sets removed (at least 1 set each), and the reason in its name
    private WorkoutDay easierDay(WorkoutDay day, String reason) {
        WorkoutDay easier = day.copy(day.getDate());
        easier.setNote(day.getNote() + " (" + reason + ")");
        for (PlannedExercise planned : easier.getExercises()) {
            int sets = planned.getSets() - (int) Math.round(planned.getSets() / 3.0);
            planned.setSets(Math.max(1, sets));
        }
        return easier;
    }

    // UC07 3b: comments that need a doctor more than a workout
    private boolean soundsSerious(String comments) {
        if (comments == null) {
            return false;
        }
        for (String words : SERIOUS_WORDS) {
            if (comments.toLowerCase().contains(words)) {
                return true;
            }
        }
        return false;
    }

    // F06: the planned exercise to use from now on, with a new stuck count of 0
    private PlannedExercise decision(PlannedExercise stuck, Exercise exercise, double weightKg, String note) {
        PlannedExercise decided = new PlannedExercise(exercise, stuck.getSets(), stuck.getReps(), weightKg);
        decided.setNote(note);
        return decided;
    }

    // reads the DAY blocks in a plan written by the AI and puts them in the plan.
    // "DAY 2026-11-03: ..." changes only that date, "DAY monday: ..." changes every monday from "from" to "end",
    // and "DAY 2026-11-03: rest" with no exercises removes that workout
    private void applyDays(WorkoutPlan plan, String text, LocalDate from, LocalDate end) {
        ArrayList<String> headers = new ArrayList<>();
        ArrayList<WorkoutDay> workouts = new ArrayList<>();
        WorkoutDay workout = null;

        for (String line : text.split("\n")) {
            line = cleanLine(line);
            if (line.toUpperCase().startsWith("DAY ")) {
                String header = line.substring(4);
                String note = "";
                if (header.contains(":")) {
                    note = header.substring(header.indexOf(":") + 1).trim();
                    header = header.substring(0, header.indexOf(":"));
                }
                workout = new WorkoutDay(null, note); // the real dates are set below
                headers.add(header);
                workouts.add(workout);
            } else if (workout != null) {
                PlannedExercise planned = readExercise(line);
                if (planned != null) {
                    workout.getExercises().add(planned);
                }
            }
        }

        for (int i = 0; i < workouts.size(); i++) {
            boolean hasExercises = !workouts.get(i).getExercises().isEmpty();
            boolean rest = !hasExercises && workouts.get(i).getNote().toLowerCase().startsWith("rest");
            // a DAY with no exercises that is not a rest day is a mistake by the AI, so it changes nothing
            if (hasExercises || rest) {
                for (LocalDate date : findDates(headers.get(i), from, end)) {
                    WorkoutDay oldDay = findDay(plan, date);
                    plan.getDays().removeIf(day -> day.getDate().equals(date));
                    if (hasExercises) {
                        WorkoutDay newDay = workouts.get(i).copy(date);
                        keepStuckCounts(oldDay, newDay);
                        plan.getDays().add(newDay);
                    }
                }
            }
        }
        plan.getDays().sort((a, b) -> a.getDate().compareTo(b.getDate()));
    }

    // a date like 2026-11-03 gives that day, and a day name like monday gives every monday from "from" to "end"
    private List<LocalDate> findDates(String header, LocalDate from, LocalDate end) {
        ArrayList<LocalDate> dates = new ArrayList<>();

        for (String word : header.trim().split(" ")) {
            word = word.replace(",", "").replace("(", "").replace(")", "").trim();
            try {
                LocalDate date = LocalDate.parse(word);
                if (!date.isBefore(from)) {
                    dates.add(date);
                }
                return dates;
            } catch (DateTimeParseException error) {
                // not a date, so check if it is a day name
            }

            for (DayOfWeek dayOfWeek : DayOfWeek.values()) {
                if (dayOfWeek.toString().equalsIgnoreCase(word)) {
                    for (LocalDate date = from; !date.isAfter(end); date = date.plusDays(1)) {
                        if (date.getDayOfWeek() == dayOfWeek) {
                            dates.add(date);
                        }
                    }
                    return dates;
                }
            }
        }
        return dates; // the header has no date or day name in it
    }

    // reads a line like "Push Up | 3 | 12 | 0", or returns null when it is not a library exercise in that format
    private PlannedExercise readExercise(String line) {
        line = line.trim();
        if (line.startsWith("|")) {
            line = line.substring(1); // the AI wrote a markdown table
        }
        String[] parts = line.split("\\|");
        if (parts.length < 4) {
            return null;
        }

        Exercise exercise = ExerciseLibrary.getInstance().findExercise(parts[0].trim());
        int sets = (int) readNumber(parts[1]);
        int reps = (int) readNumber(parts[2]);
        double weightKg = readNumber(parts[3]);
        if (exercise == null || sets < 1 || reps < 1 || weightKg < 0) {
            return null;
        }
        return new PlannedExercise(exercise, sets, reps, weightKg);
    }

    // the first number in text like "12", "8-10" or "40 kg", or -1 when there is no number
    private double readNumber(String text) {
        String number = "";
        for (char c : text.trim().toCharArray()) {
            if (Character.isDigit(c) || (c == '.' && !number.isEmpty() && !number.contains("."))) {
                number += c;
            } else if (!number.isEmpty()) {
                break;
            }
        }
        if (number.isEmpty()) {
            return -1;
        }
        return Double.parseDouble(number);
    }

    // removes the markdown that models sometimes add, like "- ", "* ", "**" and "1. "
    private String cleanLine(String line) {
        line = line.replace("**", "").trim();
        while (line.startsWith("-") || line.startsWith("*") || line.startsWith("#")) {
            line = line.substring(1).trim();
        }
        if (line.length() > 2 && Character.isDigit(line.charAt(0)) && (line.charAt(1) == '.' || line.charAt(1) == ')')) {
            line = line.substring(2).trim(); // a numbered list
        }
        return line;
    }

    private WorkoutDay findDay(WorkoutPlan plan, LocalDate date) {
        for (WorkoutDay day : plan.getDays()) {
            if (day.getDate().equals(date)) {
                return day;
            }
        }
        return null;
    }

    // an exercise the AI wrote again keeps how many workouts in a row it has been stuck (F06)
    private void keepStuckCounts(WorkoutDay oldDay, WorkoutDay newDay) {
        if (oldDay == null) {
            return;
        }
        for (PlannedExercise planned : newDay.getExercises()) {
            for (PlannedExercise old : oldDay.getExercises()) {
                if (old.getExercise().getName().equalsIgnoreCase(planned.getExercise().getName())) {
                    planned.setStuckCount(old.getStuckCount());
                }
            }
        }
    }

    // the last day the plan covers. A plan always covers whole weeks from its start date
    private LocalDate findEnd(WorkoutPlan plan) {
        LocalDate last = plan.getStartDate();
        for (WorkoutDay day : plan.getDays()) {
            if (day.getDate().isAfter(last)) {
                last = day.getDate();
            }
        }
        long weeks = ChronoUnit.DAYS.between(plan.getStartDate(), last) / 7 + 1;
        return plan.getStartDate().plusDays(weeks * 7 - 1);
    }

    // UC02 4a: a simple full body week from the exercise library, written in the same format as the AI's plans
    private String writeStarterWeek(UserProfile profile) {
        ArrayList<String> days = new ArrayList<>(profile.getAvailableDays());
        if (days.isEmpty()) {
            days.add("monday");
            days.add("wednesday");
            days.add("friday");
        }
        if (days.size() > 3) {
            // three full body workouts a week, spread out over the free days
            String first = days.get(0);
            String middle = days.get(days.size() / 2);
            String last = days.get(days.size() - 1);
            days.clear();
            days.add(first);
            days.add(middle);
            days.add(last);
        }

        int maxExercises = 5;
        if (profile.getMinutesPerWorkout() > 0) {
            maxExercises = Math.max(1, Math.min(5, profile.getMinutesPerWorkout() / 9)); // 3 sets of about 3 minutes each
        }
        int reps = 10;
        if ("intermediate".equalsIgnoreCase(profile.getExperience())) {
            reps = 8;
        }

        // one exercise for each muscle, using an exercise where it is the main (first) muscle
        String exercises = "";
        int count = 0;
        for (String muscle : STARTER_MUSCLES) {
            for (Exercise exercise : ExerciseLibrary.getInstance().search(muscle, profile.getEquipment())) {
                if (count < maxExercises && exercise.getMuscles().get(0).equalsIgnoreCase(muscle) && !isAvoided(exercise, profile)) {
                    exercises += exercise.getName() + " | 3 | " + reps + " | " + exercise.getStartingWeight() + "\n";
                    count++;
                    break;
                }
            }
        }

        String week = "";
        for (String day : days) {
            week += "DAY " + day + ": Full body starter workout\n" + exercises;
        }
        return week;
    }

    // true when the exercise goes against an "avoid:" boundary, the same rule as WorkoutPlan.checkSafety()
    private boolean isAvoided(Exercise exercise, UserProfile profile) {
        for (String boundary : profile.getBoundaries()) {
            if (boundary.toLowerCase().startsWith("avoid:")) {
                String avoid = boundary.substring(6).trim();
                if (exercise.getName().equalsIgnoreCase(avoid)) {
                    return true;
                }
                for (String muscle : exercise.getMuscles()) {
                    if (muscle.equalsIgnoreCase(avoid)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // library exercises that could replace this one: its own alternatives first, then the other exercises for its main muscle.
    // When fewer than 3 are found, the search is widened to the exercise's other muscles (UC04 2a)
    private List<Exercise> findSwapMatches(Exercise exercise, UserProfile profile) {
        ArrayList<Exercise> matches = new ArrayList<>();
        ExerciseLibrary library = ExerciseLibrary.getInstance();
        Exercise fromLibrary = library.findExercise(exercise.getName()); // the library's copy has the alternatives
        if (fromLibrary == null) {
            return matches;
        }

        for (Exercise alternative : fromLibrary.getAlternatives()) {
            addMatch(matches, alternative, fromLibrary, profile);
        }
        for (Exercise match : library.search(fromLibrary.getMuscles().get(0), profile.getEquipment())) {
            addMatch(matches, match, fromLibrary, profile);
        }
        if (matches.size() < 3) {
            for (String muscle : fromLibrary.getMuscles()) {
                for (Exercise match : library.search(muscle, profile.getEquipment())) {
                    addMatch(matches, match, fromLibrary, profile);
                }
            }
        }
        return matches;
    }

    // adds the match if it is a different exercise that fits the user's equipment and boundaries
    private void addMatch(List<Exercise> matches, Exercise match, Exercise exercise, UserProfile profile) {
        boolean hasEquipment = match.getEquipment().equals("none");
        for (String item : profile.getEquipment()) {
            if (item.equalsIgnoreCase(match.getEquipment())) {
                hasEquipment = true;
            }
        }
        if (match != exercise && !matches.contains(match) && hasEquipment && !isAvoided(match, profile)) {
            matches.add(match);
        }
    }

    // true when one of the options is already this exercise, with or without an explanation
    private boolean hasOption(List<String> options, String name) {
        for (String option : options) {
            if (option.equals(name) || option.startsWith(name + ":")) {
                return true;
            }
        }
        return false;
    }

    // the calculator tool: "targets" gives the user's daily targets, and numbers with + or - between them are added
    // up or taken away. Anything else, like 3 * 400, gets the instructions back instead of a wrong answer
    private String useCalculator(String input) {
        if (input.trim().equalsIgnoreCase("targets")) {
            if (profile == null) {
                return "There is no profile yet, so there are no targets.";
            }
            Map<String, Integer> targets = profile.calculateTargets();
            return "Daily targets: " + targets.get("calories") + " calories, " + targets.get("protein") + " g protein, "
                    + targets.get("carbs") + " g carbs, " + targets.get("fat") + " g fat";
        }

        String instructions = "The calculator adds numbers like 450 + 620, takes them away like 2000 - 650, "
                + "or gives the daily targets with: TOOL calculator: targets";
        double total = 0;
        for (String part : input.trim().split("(?=[+-])")) { // "2000 - 650 + 100" becomes "2000 ", "- 650 ", "+ 100"
            String term = part.trim();
            boolean minus = term.startsWith("-");
            if (term.startsWith("+") || term.startsWith("-")) {
                term = term.substring(1);
            }
            if (countNumbers(term) != 1) {
                return instructions; // no number, or two numbers with something like * between them
            }
            if (minus) {
                total -= readNumber(term);
            } else {
                total += readNumber(term);
            }
        }
        return input.trim() + " = " + total;
    }

    // how many separate numbers are in the text, so "3 * 400" (2 numbers) is not read as just 3
    private int countNumbers(String text) {
        int count = 0;
        boolean inNumber = false;
        for (char c : text.toCharArray()) {
            boolean partOfNumber = Character.isDigit(c) || (c == '.' && inNumber);
            if (partOfNumber && !inNumber) {
                count++;
            }
            inNumber = partOfNumber;
        }
        return count;
    }

    // adds a fact to the memory, at most MAX_MEMORY facts and no fact twice
    private void remember(String fact) {
        if (memory.contains(fact)) {
            return;
        }
        memory.add(fact);
        if (memory.size() > MAX_MEMORY) {
            memory.remove(0);
        }
    }

    private void rememberCoachAnswer(String answer) {
        if (answer == null || answer.isBlank()) return;
        String concise = answer.length() > MAX_COACH_ANSWER_CHARS ? answer.substring(0, MAX_COACH_ANSWER_CHARS) : answer;
        recentCoachAnswers.add(concise);
        while (recentCoachAnswers.size() > MAX_RECENT_COACH_ANSWERS) recentCoachAnswers.remove(0);
    }

    // UC11 1: this week's numbers, worked out by code
    private String weekNumbers(WorkoutPlan plan, LocalDate monday, LocalDate sunday) {
        int workouts = 0;
        int sets = 0;
        double lifted = 0;
        ArrayList<String> exercises = new ArrayList<>();
        for (WorkoutLog log : history.getRecentWorkouts(7)) {
            if (!log.getDate().isBefore(monday)) {
                workouts++;
                sets += log.getSets().size();
                lifted += log.getWeightLifted();
                for (SetLog set : log.getSets()) {
                    if (!exercises.contains(set.getExerciseName())) {
                        exercises.add(set.getExerciseName());
                    }
                }
            }
        }
        int planned = 0;
        if (plan != null) {
            for (WorkoutDay day : plan.getDays()) {
                if (!day.getDate().isBefore(monday) && !day.getDate().isAfter(sunday)) {
                    planned++;
                }
            }
        }
        int checkIns = 0;
        int scoreTotal = 0;
        for (CheckIn checkIn : history.getRecentCheckIns(7)) {
            if (!checkIn.getDate().isBefore(monday)) {
                checkIns++;
                scoreTotal += checkIn.calculateScore();
            }
        }

        String text = "This week in numbers:\n"
                + "- Workouts: " + workouts + " of " + planned + " planned\n"
                + "- Sets: " + sets + ", with " + lifted + " kg lifted in total\n"
                + "- Daily check-ins: " + checkIns;
        if (checkIns > 0) {
            text += ", with an average score of " + Math.round((double) scoreTotal / checkIns) + " out of 100";
        }
        text += "\n";

        // a new record is this week's heaviest set beating every earlier week
        for (String exercise : exercises) {
            double before = 0;
            double thisWeek = 0;
            for (Map.Entry<LocalDate, Double> entry : history.getProgress(exercise).entrySet()) {
                if (entry.getKey().isBefore(monday)) {
                    before = Math.max(before, entry.getValue());
                } else {
                    thisWeek = Math.max(thisWeek, entry.getValue());
                }
            }
            if (before > 0 && thisWeek > before) {
                text += "- New record: " + exercise + " at " + thisWeek + " kg (the best before was " + before + " kg)\n";
            }
        }
        return text;
    }

    // the plan from today to 6 days from now, in the same format the AI writes
    private String describeNextWeek(WorkoutPlan plan) {
        String text = "";
        for (WorkoutDay day : plan.getDays()) {
            if (!day.getDate().isBefore(LocalDate.now()) && day.getDate().isBefore(LocalDate.now().plusDays(7))) {
                text += describeDay(day);
            }
        }
        if (text.isEmpty()) {
            return "(no workouts in the next 7 days)\n";
        }
        return text;
    }

    // reads "Chicken rice bowl | chicken, rice, broccoli | 650 | 45" into
    // "Chicken rice bowl: chicken, rice, broccoli (about 650 calories, 45 g protein)", or null when it is not in that format
    private String readMealIdea(String line) {
        String[] parts = line.split("\\|");
        if (parts.length < 4 || parts[0].isBlank()) {
            return null;
        }
        double calories = readNumber(parts[2]);
        double protein = readNumber(parts[3]);
        if (calories < 0 || protein < 0) {
            return null;
        }
        return parts[0].trim() + ": " + parts[1].trim() + " (about " + (int) calories + " calories, " + (int) protein + " g protein)";
    }

    // the fixed allergy check: true when the meal has one of the allergies, or a food that belongs to one (UC10 5a)
    private boolean hasAllergy(String meal, List<String> allergies) {
        String text = meal.toLowerCase();
        for (String allergy : allergies) {
            String food = allergy;
            if (food.endsWith("s")) {
                food = food.substring(0, food.length() - 1); // peanuts becomes peanut, so "peanut butter" is found
            }
            if (text.contains(food)) {
                return true;
            }
            for (String[] group : ALLERGY_FOODS) {
                if (food.equals(group[0]) || food.endsWith(" " + group[0])) {
                    for (String groupFood : group) {
                        if (text.contains(groupFood)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
