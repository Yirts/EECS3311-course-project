package fitnesscoach.eval;

import fitnesscoach.controller.FitnessAppFacade;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.json.JSONObject;

public final class EvalMain {
    private EvalMain() { }
    public static void main(String[] args) {
        if(args.length!=1 || !args[0].equals("--eval-session")) { System.err.println("Usage: java -jar my-agent.jar --eval-session"); System.exit(2); }
        PrintWriter json = new PrintWriter(System.out,true,StandardCharsets.UTF_8);
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.err),true,StandardCharsets.UTF_8));
        Path folder=null;
        try {
            folder=DemoCaseData.create(); final Path cleanup=folder;
            Runtime.getRuntime().addShutdownHook(new Thread(()->deleteTree(cleanup)));
            FitnessAppFacade app=new FitnessAppFacade(folder.toString(),folder.resolve("no-dotenv").toString(),"claude");
            EvalSession session=new EvalSession(app);
            BufferedReader in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8)); String line;
            while((line=in.readLine())!=null) {
                json.println(processLine(line, session));
                if(json.checkError()) { System.err.println("Response pipe closed."); System.exit(1); }
            }
        } catch(Exception e) { System.err.println("Evaluation session failed."); System.exit(1); }
    }
    static String processLine(String line, EvalSession session) {
        JSONObject req = new JSONObject(line);
        String id = req.getString("id"), answer;
        boolean exported = false;
        EvalTrace trace = null;
        try { trace = EvalTrace.fromSettings(req.getJSONObject("otlp")); EvalTelemetry.activate(trace.tracer()); }
        catch (RuntimeException e) { System.err.println("Trace setup failed; answering without telemetry."); }
        try {
            var span = EvalTelemetry.start("invoke_agent", io.opentelemetry.api.trace.SpanKind.INTERNAL);
            EvalTelemetry.operation(span, "invoke_agent");
            try (var scope = EvalTelemetry.makeCurrent(span)) { answer = session.answer(req.getString("input")); EvalTelemetry.end(span, answer, null); }
            catch (RuntimeException e) { EvalTelemetry.end(span, null, e); throw e; }
            if (trace != null) { try { trace.requireDelivered(); exported = true; }
                catch (RuntimeException e) { System.err.println("Trace export incomplete."); } }
        } finally { EvalTelemetry.clear(); if (trace != null) trace.close(); }
        return new JSONObject().put("id", id).put("output", answer).put("telemetry_export_ok", exported).toString();
    }
    private static void deleteTree(Path p) { try(var s=Files.walk(p)){ s.sorted(java.util.Comparator.reverseOrder()).forEach(x->{try{Files.deleteIfExists(x);}catch(IOException ignored){}});}catch(IOException ignored){} }
}
