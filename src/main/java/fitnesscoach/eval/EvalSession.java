package fitnesscoach.eval;

import fitnesscoach.controller.FitnessAppFacade;
import fitnesscoach.plan.PlannedExercise;
import fitnesscoach.plan.WorkoutDay;
import fitnesscoach.plan.WorkoutPlan;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

public final class EvalSession {
    private static final String CHANGE_INSTRUCTIONS = "Evaluation instructions: Answer the user's fitness question normally. If they ask to change the workout plan, reply with one line beginning CHANGE: followed by the requested change in plain words. If the request is unclear, ask one short follow-up question.";
    private static final String DECISION_INSTRUCTIONS = "Evaluation instructions: The user is responding to a pending workout plan change. Answer with only YES if they agree to the change, only NO if they decline it or want the old plan, or a normal fitness answer otherwise.";
    private final FitnessAppFacade app;
    private WorkoutPlan proposed;
    public EvalSession(FitnessAppFacade app) { this.app = app; }

    public String answer(String input) {
        String text = input.trim();
        if (proposed != null) {
            String decision = app.askCoach(text, DECISION_INSTRUCTIONS).trim();
            if (decision.equalsIgnoreCase("YES")) { app.acceptPlan(proposed); proposed = null; return "Plan change saved."; }
            if (decision.equalsIgnoreCase("NO")) { app.undoChange(); proposed = null; return "Plan unchanged; proposed change discarded."; }
            return decision + "\nA plan change is still waiting. Reply yes to save it or no to discard it.";
        }
        String reply = app.askCoach(text, CHANGE_INSTRUCTIONS);
        String change = changeLine(reply);
        if (change == null) return reply;
        Span tool = EvalTelemetry.start("execute_tool plan_change", SpanKind.INTERNAL);
        EvalTelemetry.operation(tool, "execute_tool");
        if (tool.isRecording()) { tool.setAttribute("gen_ai.tool.name", "plan_change"); tool.setAttribute("gen_ai.tool.call.arguments", change); }
        try {
            proposed = app.requestChange(change);
            String result = proposed == null ? "The coach is offline; no change was proposed." : diff(app.getCurrentPlan(), proposed);
            if (proposed != null && app.getProfile() != null && !proposed.checkSafety(app.getProfile()).isEmpty()) result += "Safety warnings: " + String.join("; ", proposed.checkSafety(app.getProfile())) + "\n";
            EvalTelemetry.toolResult(tool, result);
            EvalTelemetry.end(tool, null, null);
            return proposed == null ? result : "CHANGE: Proposed changes:\n" + result + "Reply yes to save, or no to discard.";
        } catch (RuntimeException e) { EvalTelemetry.end(tool, null, e); throw e; }
    }
    private static String changeLine(String reply) {
        for (String line : reply.split("\\R")) if (line.trim().startsWith("CHANGE:")) return line.trim().substring(7).trim();
        return null;
    }
    private static String diff(WorkoutPlan oldPlan, WorkoutPlan newPlan) {
        Map<LocalDate,String> oldDays = describe(oldPlan), newDays = describe(newPlan);
        StringBuilder out = new StringBuilder();
        for (var e : newDays.entrySet()) if (!e.getValue().equals(oldDays.get(e.getKey()))) out.append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        for (var e : oldDays.entrySet()) if (!newDays.containsKey(e.getKey())) out.append(e.getKey()).append(": removed workout\n");
        if (out.length() == 0) out.append("No visible day differences in the proposal.\n");
        return out.toString();
    }
    private static Map<LocalDate,String> describe(WorkoutPlan plan) {
        Map<LocalDate,String> out = new LinkedHashMap<>();
        if (plan != null) for (WorkoutDay day : plan.getDays()) {
            StringBuilder b = new StringBuilder(day.getNote()).append(": ");
            for (PlannedExercise x : day.getExercises()) b.append(x.getExercise().getName()).append(' ').append(x.getSets()).append('x').append(x.getReps()).append(" @ ").append(x.getWeightKg()).append("kg; ");
            out.put(day.getDate(), b.toString());
        }
        return out;
    }
}
