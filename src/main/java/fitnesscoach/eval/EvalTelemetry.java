package fitnesscoach.eval;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import org.json.JSONArray;
import org.json.JSONObject;

public final class EvalTelemetry {
    private static final ThreadLocal<Tracer> TRACER = new ThreadLocal<>();
    private EvalTelemetry() { }
    public static void activate(Tracer tracer) { TRACER.set(tracer); }
    public static void clear() { TRACER.remove(); }
    public static Span start(String name, SpanKind kind) {
        Tracer tracer = TRACER.get();
        return tracer == null ? Span.getInvalid() : tracer.spanBuilder(name).setSpanKind(kind).startSpan();
    }
    public static io.opentelemetry.context.Scope makeCurrent(Span span) { return span.makeCurrent(); }
    public static void operation(Span span, String name) { if (span.isRecording()) span.setAttribute("gen_ai.operation.name", name); }
    public static void toolResult(Span span, String result) { if (span.isRecording()) span.setAttribute("gen_ai.tool.call.result", result); }
    public static Span model(String model, String prompt) {
        Span span = start("chat " + model, SpanKind.CLIENT);
        if (span.isRecording()) {
            span.setAttribute("gen_ai.system", "anthropic");
            span.setAttribute("gen_ai.request.model", model);
            span.setAttribute("gen_ai.operation.name", "chat");
            span.setAttribute("gen_ai.input.messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt)).toString());
        }
        return span;
    }
    public static void end(Span span, String output, Throwable error) {
        if (span == null || !span.isRecording()) return;
        if (output != null) span.setAttribute("gen_ai.output.messages", new org.json.JSONArray().put(new org.json.JSONObject().put("role", "assistant").put("content", output)).toString());
        if (error != null) { span.recordException(error); span.setStatus(StatusCode.ERROR); }
        span.end();
    }
}
