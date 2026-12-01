package fitnesscoach.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import fitnesscoach.history.WorkoutHistory;

/**
 * Stage 3: OllamaClient and LlamaAdapter against a small fake Ollama server on this computer, so the real HTTP
 * requests and answers are tested without the Llama model.
 */
class OllamaClientTester {
    private HttpServer server;
    private boolean stopped;
    private String url;
    private String chatAnswer = "{\"message\": {\"role\": \"assistant\", \"content\": \"Rest days help you recover.\"}}";
    private int chatStatus = 200;
    private String tagsAnswer = "{\"models\": [{\"name\": \"llama3.2:latest\"}, {\"name\": \"mistral:latest\"}]}";
    private String lastRequestBody;

    @BeforeEach
    void startFakeOllama() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // port 0 picks a free port
        server.createContext("/api/chat", exchange -> {
            lastRequestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            reply(exchange, chatStatus, chatAnswer);
        });
        server.createContext("/api/tags", exchange -> reply(exchange, 200, tagsAnswer));
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopFakeOllama() {
        if (!stopped) {
            server.stop(0);
            stopped = true;
        }
    }

    // ----- chat() -----

    @Test
    void chatGivesBackTheModelsAnswer() {
        assertEquals("Rest days help you recover.", new OllamaClient(url).chat("llama3.2", "Why rest?"));
    }

    @Test
    void chatSendsTheModelThePromptAndNoStreaming() {
        new OllamaClient(url).chat("llama3.2", "Why rest?");

        JsonObject body = JsonParser.parseString(lastRequestBody).getAsJsonObject();
        assertEquals("llama3.2", body.get("model").getAsString());
        assertFalse(body.get("stream").getAsBoolean());
        assertEquals("Why rest?", firstMessage(body));
        assertEquals(8192, body.getAsJsonObject("options").get("num_ctx").getAsInt());
    }

    @Test
    void chatKeepsQuotesAndNewLinesInThePrompt() {
        new OllamaClient(url).chat("llama3.2", "Say \"hi\"\nthen stop");

        assertEquals("Say \"hi\"\nthen stop", firstMessage(JsonParser.parseString(lastRequestBody).getAsJsonObject()));
    }

    @Test
    void chatWithAnErrorFromOllamaThrows() {
        chatStatus = 404;
        chatAnswer = "{\"error\": \"model 'llama3.2' not found\"}";

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new OllamaClient(url).chat("llama3.2", "Hi"));
        assertTrue(error.getMessage().contains("error 404"));
    }

    @Test
    void chatWithAnAnswerThatIsNotJsonThrows() {
        chatAnswer = "this is not json";

        assertThrows(RuntimeException.class, () -> new OllamaClient(url).chat("llama3.2", "Hi"));
    }

    @Test
    void chatWhenOllamaIsNotRunningThrows() {
        stopFakeOllama();

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new OllamaClient(url).chat("llama3.2", "Hi"));
        assertTrue(error.getMessage().contains("Could not reach Ollama"));
    }

    // ----- listModels() -----

    @Test
    void listModelsReadsTheModelNames() {
        assertEquals(List.of("llama3.2:latest", "mistral:latest"), new OllamaClient(url).listModels());
    }

    @Test
    void listModelsWithABrokenAnswerIsEmpty() {
        tagsAnswer = "<html>not ollama</html>";

        assertTrue(new OllamaClient(url).listModels().isEmpty());
    }

    // ----- LlamaAdapter, OllamaClient and FitnessAgent together -----

    @Test
    void llamaAdapterIsAvailableWhenTheServerHasTheModel() {
        assertTrue(new LlamaAdapter(new OllamaClient(url), "llama3.2").isAvailable());
    }

    @Test
    void llamaAdapterIsNotAvailableWhenTheServerDoesNotHaveTheModel() {
        tagsAnswer = "{\"models\": [{\"name\": \"mistral:latest\"}]}";

        assertFalse(new LlamaAdapter(new OllamaClient(url), "llama3.2").isAvailable());
    }

    @Test
    void theAgentCanAnswerThroughTheFakeServer() {
        LlamaAdapter llama = new LlamaAdapter(new OllamaClient(url), "llama3.2");
        FitnessAgent agent = new FitnessAgent(llama, null, new WorkoutHistory());

        assertEquals("Rest days help you recover.", agent.answerQuestion("Why do I need rest days?"));
        assertTrue(lastRequestBody.contains("Why do I need rest days?"));
    }

    @Test
    void theAgentGivesTheOfflineMessageWhenTheServerFails() {
        chatStatus = 500;
        chatAnswer = "{\"error\": \"out of memory\"}";
        FitnessAgent agent = new FitnessAgent(new LlamaAdapter(new OllamaClient(url), "llama3.2"), null, new WorkoutHistory());

        assertTrue(agent.answerQuestion("Why do I need rest days?").contains("offline"));
    }

    // the text of the first message in a chat request
    private static String firstMessage(JsonObject body) {
        return body.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
    }

    private static void reply(HttpExchange exchange, int status, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
