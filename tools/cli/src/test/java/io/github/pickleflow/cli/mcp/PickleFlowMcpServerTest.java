package io.github.pickleflow.cli.mcp;

import io.modelcontextprotocol.server.McpSyncServer;
import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowMcpServerTest {

    @TempDir
    Path workspace;

    private WorkspaceIndex index;
    private PipedOutputStream clientOut;
    private PipedInputStream clientIn;
    private PrintWriter writer;
    private BufferedReader reader;
    private McpSyncServer server;

    @BeforeEach
    void setUp() throws Exception {
        TagType retry = new TagType(
                "shop.Retry",
                "Retry",
                List.of("Flaky"),
                "Retries failing scenarios",
                List.of(MetaTarget.SCENARIO),
                false,
                "",
                List.of(TagAttribute.of("max", AttributeType.of(AttributeType.Kind.INT), 2))
        );
        StepType step1 = new StepType(
                "CartSteps#add",
                StepType.Kind.WHEN,
                "the customer adds {sku}",
                StepType.PatternKind.EXPRESSION,
                List.of(StepType.Parameter.of("sku", "String")),
                StepType.Argument.DATA_TABLE,
                "Adds an item",
                "",
                "@Retry",
                new StepType.TableHeader(List.of("sku", "qty"), false)
        );
        StepType step2 = StepType.of("CartSteps#total", StepType.Kind.THEN, "the total is {int}");
        StepType stepUnused = StepType.of("CartSteps#unused", StepType.Kind.GIVEN, "an unused step");
        ParameterTypeSchema sku = new ParameterTypeSchema(
                "{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "String", "SKU code", "ABC-1234");

        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .tagType(retry)
                .stepType(step1)
                .stepType(step2)
                .stepType(stepUnused)
                .parameterType(sku)
                .build();

        Path dotPickleflow = workspace.resolve(".pickleflow");
        Files.createDirectories(dotPickleflow);
        Files.writeString(dotPickleflow.resolve("vocabulary.json"),
                JsonCodec.toJson(Vocabularies.write(vocabulary)), StandardCharsets.UTF_8);

        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "features": ["features/**/*.feature"],
                  "vocabularies": [".pickleflow/vocabulary.json"],
                  "producers": [
                    { "name": "echo", "run": "echo produced", "watch": [] }
                  ],
                  "runners": {
                    "default": "echo runner:{query}:{path}"
                  },
                  "strictTags": false
                }
                """, StandardCharsets.UTF_8);

        Path featureDir = workspace.resolve("features");
        Files.createDirectories(featureDir);
        Files.writeString(featureDir.resolve("cart.feature"), """
                # extended: true
                Feature: Cart

                  @Smoke
                  @Retry(max = 3)
                  Scenario: Add item
                    When the customer adds ABC-1234
                      | sku      | qty |
                      | ABC-1234 | 1   |
                    Then the total is 10
                """, StandardCharsets.UTF_8);

        index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));
        clientOut = new PipedOutputStream();
        PipedInputStream serverIn = new PipedInputStream(clientOut, 65536);
        PipedOutputStream serverOut = new PipedOutputStream();
        clientIn = new PipedInputStream(serverOut, 65536);
        writer = new PrintWriter(new OutputStreamWriter(clientOut, StandardCharsets.UTF_8), true);
        reader = new BufferedReader(new InputStreamReader(clientIn, StandardCharsets.UTF_8));
        server = PickleFlowMcpServer.start(index, serverIn, serverOut);
    }

    @AfterEach
    void tearDown() throws Exception {
        clientOut.close();
        server.closeGracefully();
        clientIn.close();
    }

    @Test
    void handlesInitializeToolsResourcesAndPrompts() throws Exception {
        Map<String, @Nullable Object> init = sendRequest(req(1, "initialize", Map.of(
                "protocolVersion", "2024-11-05",
                "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1.0.0")
        )));
        Map<String, @Nullable Object> initResult = obj(init.get("result"));
        assertThat(obj(initResult.get("serverInfo")).get("name")).isEqualTo("pickleflow");

        sendNotification("notifications/initialized");

        Map<String, @Nullable Object> ping = sendRequest(req(2, "ping", Map.of()));
        assertThat(ping.get("error")).isNull();

        Map<String, @Nullable Object> toolsResp = sendRequest(req(3, "tools/list", Map.of()));
        List<Object> tools = list(obj(toolsResp.get("result")).get("tools"));
        assertThat(tools).hasSize(18);

        Map<String, @Nullable Object> resourcesResp = sendRequest(req(4, "resources/list", Map.of()));
        List<Object> resources = list(obj(resourcesResp.get("result")).get("resources"));
        assertThat(resources).hasSize(3);

        String vocabJson = readResourceText(5, McpContent.VOCABULARY_URI);
        assertThat(vocabJson).contains("the customer adds {sku}");

        String configJson = readResourceText(6, McpContent.CONFIG_URI);
        assertThat(configJson).contains("echo runner:{query}:{path}");

        String guideText = readResourceText(7, McpContent.GUIDE_URI);
        assertThat(guideText).contains("# extended: true").contains("@Retry");

        Map<String, @Nullable Object> promptsResp = sendRequest(req(8, "prompts/list", Map.of()));
        List<Object> prompts = list(obj(promptsResp.get("result")).get("prompts"));
        assertThat(prompts).hasSize(2);

        Map<String, @Nullable Object> writePrompt = sendRequest(req(9, "prompts/get", Map.of(
                "name", "write_scenario",
                "arguments", Map.of("goal", "expired coupon", "featurePath", "features/cart.feature")
        )));
        List<Object> messages = list(obj(writePrompt.get("result")).get("messages"));
        String promptText = (String) obj(obj(messages.get(0)).get("content")).get("text");
        assertThat(promptText).contains("expired coupon").contains("features/cart.feature");

        Map<String, @Nullable Object> auditPrompt = sendRequest(req(10, "prompts/get", Map.of(
                "name", "audit_workspace",
                "arguments", Map.of()
        )));
        assertThat(list(obj(auditPrompt.get("result")).get("messages"))).hasSize(1);
    }

    @Test
    void executesAllToolsIncludingAnalysisEditingAndRunners() throws Exception {
        sendRequest(req(1, "initialize", Map.of(
                "protocolVersion", "2024-11-05",
                "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1.0.0")
        )));
        sendNotification("notifications/initialized");

        Map<String, @Nullable Object> summary = toolPayload(sendRequest(
                toolCall(2, McpTools.TOOL_VOCABULARY_SUMMARY, Map.of())));
        assertThat(obj(summary.get("counts")).get("stepTypes")).isEqualTo(3L);

        Map<String, @Nullable Object> refreshed = toolPayload(sendRequest(
                toolCall(3, McpTools.TOOL_REFRESH_VOCABULARY, Map.of("producer", "echo"))));
        assertThat(list(refreshed.get("producers"))).hasSize(1);
        assertThat(obj(list(refreshed.get("producers")).get(0)).get("exitCode")).isEqualTo(0L);

        Map<String, @Nullable Object> steps = toolPayload(sendRequest(
                toolCall(4, McpTools.TOOL_SEARCH_STEPS, Map.of("query", "customer", "kind", "WHEN"))));
        assertThat(steps.get("count")).isEqualTo(1L);
        assertThat(obj(list(steps.get("steps")).get(0)).get("where")).isEqualTo("@Retry");

        Map<String, @Nullable Object> tags = toolPayload(sendRequest(
                toolCall(5, McpTools.TOOL_LIST_TAGS, Map.of("query", "Flaky"))));
        assertThat(tags.get("count")).isEqualTo(1L);

        Map<String, @Nullable Object> params = toolPayload(sendRequest(
                toolCall(6, McpTools.TOOL_LIST_PARAMETER_TYPES, Map.of("query", "sku"))));
        assertThat(params.get("count")).isEqualTo(1L);

        Map<String, @Nullable Object> validFeature = toolPayload(sendRequest(
                toolCall(7, McpTools.TOOL_VALIDATE_FEATURE, Map.of("path", "features/cart.feature"))));
        assertThat(validFeature.get("valid")).isEqualTo(true);

        Map<String, @Nullable Object> workspaceValid = toolPayload(sendRequest(
                toolCall(8, McpTools.TOOL_VALIDATE_FEATURE, Map.of())));
        assertThat(workspaceValid.get("valid")).isEqualTo(true);
        assertThat(workspaceValid.get("fileCount")).isEqualTo(1L);

        Map<String, @Nullable Object> invalidFeature = toolPayload(sendRequest(
                toolCall(9, McpTools.TOOL_VALIDATE_FEATURE, Map.of("content", """
                        Feature: Broken
                          @Retry(max = 2)
                          Scenario: Unknown step
                            Given an unimplemented step with 42 items
                        """))));
        assertThat(invalidFeature.get("warningCount")).isEqualTo(2L);
        assertThat(list(invalidFeature.get("quickFixes"))).isNotEmpty();
        assertThat(list(invalidFeature.get("stepSnippets"))).hasSize(1);

        Map<String, @Nullable Object> queryMatches = toolPayload(sendRequest(
                toolCall(10, McpTools.TOOL_QUERY_SCENARIOS, Map.of("query", "@Retry(max >= 2)"))));
        assertThat(queryMatches.get("count")).isEqualTo(1L);

        Map<String, @Nullable Object> usages = toolPayload(sendRequest(
                toolCall(11, McpTools.TOOL_FIND_STEP_USAGES, Map.of("stepId", "CartSteps#total"))));
        assertThat(usages.get("count")).isEqualTo(1L);
        assertThat(obj(list(usages.get("usages")).get(0)).get("text")).isEqualTo("the total is 10");

        Map<String, @Nullable Object> unused = toolPayload(sendRequest(
                toolCall(12, McpTools.TOOL_FIND_UNUSED_STEPS, Map.of())));
        assertThat(unused.get("count")).isEqualTo(1L);
        assertThat(obj(list(unused.get("unusedSteps")).get(0)).get("id")).isEqualTo("CartSteps#unused");

        Map<String, @Nullable Object> outline = toolPayload(sendRequest(
                toolCall(13, McpTools.TOOL_FEATURE_OUTLINE, Map.of("path", "features/cart.feature"))));
        assertThat(list(outline.get("symbols"))).hasSize(1);

        Map<String, @Nullable Object> renamePreview = toolPayload(sendRequest(
                toolCall(14, McpTools.TOOL_RENAME_TAG, Map.of(
                        "oldName", "Smoke",
                        "newName", "Fast",
                        "write", false))));
        assertThat(renamePreview.get("filesChanged")).isEqualTo(1L);
        assertThat(renamePreview.get("written")).isEqualTo(false);
        assertThat(Files.readString(workspace.resolve("features/cart.feature"))).contains("@Smoke");

        Map<String, @Nullable Object> renameApplied = toolPayload(sendRequest(
                toolCall(15, McpTools.TOOL_RENAME_TAG, Map.of(
                        "oldName", "Smoke",
                        "newName", "Fast",
                        "write", true))));
        assertThat(renameApplied.get("written")).isEqualTo(true);
        assertThat(Files.readString(workspace.resolve("features/cart.feature"))).contains("@Fast");

        Map<String, @Nullable Object> formatted = toolPayload(sendRequest(
                toolCall(16, McpTools.TOOL_FORMAT_FEATURE, Map.of(
                        "path", "features/unformatted.feature",
                        "content", "Feature:   Messy\nScenario:  Clean\nGiven  an unused step\n",
                        "write", true))));
        assertThat(formatted.get("written")).isEqualTo(true);

        Map<String, @Nullable Object> runResult = toolPayload(sendRequest(
                toolCall(17, McpTools.TOOL_RUN_SCENARIOS, Map.of(
                        "query", "@Fast",
                        "path", "features/cart.feature"))));
        assertThat(runResult.get("passed")).isEqualTo(true);
        assertThat((String) runResult.get("output")).contains("runner:@Fast:features/cart.feature");

        Map<String, @Nullable Object> badQuery = sendRequest(
                toolCall(18, McpTools.TOOL_QUERY_SCENARIOS, Map.of("query", "@Broken AND")));
        assertThat(obj(badQuery.get("result")).get("isError")).isEqualTo(true);

        Map<String, @Nullable Object> unknownMethod = sendRequest(req(19, "unknown/method", Map.of()));
        assertThat(unknownMethod.get("error")).isNotNull();
    }

    @Test
    void formatFeatureRefusesToReadNonFeatureWorkspaceFiles() throws Exception {
        Files.writeString(workspace.resolve(".env"), "API_SECRET=hunter2\n", StandardCharsets.UTF_8);
        sendRequest(req(1, "initialize", Map.of("protocolVersion", "2024-11-05")));
        sendNotification("notifications/initialized");

        Map<String, @Nullable Object> response = sendRequest(
                toolCall(2, McpTools.TOOL_FORMAT_FEATURE, Map.of("path", ".env", "write", false)));
        assertThat(obj(response.get("result")).get("isError")).isEqualTo(true);
    }

    private @Nullable String readResourceText(int id, String uri) throws Exception {
        Map<String, @Nullable Object> resp = sendRequest(req(id, "resources/read", Map.of("uri", uri)));
        List<Object> contents = list(obj(resp.get("result")).get("contents"));
        return (String) obj(contents.get(0)).get("text");
    }

    private Map<String, @Nullable Object> sendRequest(Map<String, ?> request) throws Exception {
        writer.println(JsonCodec.toJson(request));
        String line = reader.readLine();
        assertThat(line).isNotNull();
        return JsonCodec.parseObject(line);
    }

    private void sendNotification(String method) {
        writer.println(JsonCodec.toJson(Map.of("jsonrpc", "2.0", "method", method)));
    }

    private static Map<String, Object> req(int id, String method, Map<String, ?> params) {
        return Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params);
    }

    private static Map<String, Object> toolCall(int id, String name, Map<String, ?> arguments) {
        return req(id, "tools/call", Map.of("name", name, "arguments", arguments));
    }

    private static Map<String, @Nullable Object> toolPayload(Map<String, @Nullable Object> response) {
        Map<String, @Nullable Object> result = obj(response.get("result"));
        assertThat(result.get("isError")).isEqualTo(false);
        List<Object> content = list(result.get("content"));
        String text = (String) obj(content.get(0)).get("text");
        assertThat(text).isNotNull();
        return JsonCodec.parseObject(text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, @Nullable Object> obj(@Nullable Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, @Nullable Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(@Nullable Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<Object>) value;
    }
}
