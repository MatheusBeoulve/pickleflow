package demo;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.util.ArrayList;
import java.util.List;

public class ShopGlue {

    public record Item(String sku) {}

    public record OrderPayload(String body) {}

    private final List<String> stocked = new ArrayList<>();
    private final List<String> bought = new ArrayList<>();
    private final List<OrderPayload> payloads = new ArrayList<>();
    private final List<String> auditLog = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private final List<Item> catalogItems = new ArrayList<>();
    private String tenant = "";
    private String environment = "";
    private int totalCount;
    private int balanceCents;
    private boolean confirmed;

    @ParameterType(value = "{sku}", regexps = "SKU-\\d+", description = "Catalog SKU")
    public String sku(String raw) {
        return raw;
    }

    @DataTableType
    public List<Item> items(DataTable table) {
        List<Item> parsed = new ArrayList<>(table.rows().size());
        for (List<String> row : table.rows()) {
            if (!row.isEmpty()) {
                parsed.add(new Item(row.get(0)));
            }
        }
        return List.copyOf(parsed);
    }

    @DocStringType("json")
    public OrderPayload json(String raw) {
        validateJsonObjectOrArray(raw);
        return new OrderPayload(raw);
    }

    @Given(value = "a stocked item {sku}", description = "Stocks an item")
    public void stock(String sku) {
        stocked.add(sku);
    }

    @Given("the following catalog items:")
    public void catalog(List<Item> items) {
        catalogItems.addAll(items);
    }

    @Given(value = "a legacy stocked item {sku}", deprecated = "Use 'a stocked item {sku}' instead")
    public void legacyStock(String sku) {
        stocked.add(sku);
    }

    @Deprecated
    @Given("an old java step")
    public void oldJavaStep() {}

    @Given("the environment is {string}")
    public void env(String env) {
        this.environment = env;
    }

    @Given("a customer note {string}")
    public void note(String note) {
        notes.add(note);
    }

    @Arrange("a configured tenant {word}")
    public void tenant(String tenant) {
        this.tenant = tenant;
    }

    @Step("audit log records {string}")
    public void auditAny(String msg) {
        auditLog.add(msg);
    }

    @Step("price is {float} for {word}")
    @Step("cost is {float} for {word}")
    public void price(double amount, String currency) {
        if (amount < 0 || currency.isBlank()) {
            throw new IllegalArgumentException("Invalid price");
        }
    }

    @When("the total count is {int}")
    public void count(int n) {
        this.totalCount = n;
    }

    @Then(value = "^balance equals (\\d+)\\.(\\d{2})$", patternKind = StepType.PatternKind.REGEX)
    public void balance(int units, int cents) {
        this.balanceCents = units * 100 + cents;
    }

    @When("the customer buys {sku}")
    public void buy(String sku) {
        bought.add(sku);
    }

    @When("the order payload is:")
    public void payload(OrderPayload payload) {
        payloads.add(payload);
    }

    @When("the customer cancels order {int}")
    public void cancelByExpr(int orderId) {}

    @When(value = "^the customer cancels order (\\d+)$", patternKind = StepType.PatternKind.REGEX)
    public void cancelByRegex(int orderId) {}

    @Then("the order is confirmed")
    public void confirmed() {
        this.confirmed = true;
        if (!confirmed || environment == null || tenant == null || notes == null || stocked == null
                || bought == null || payloads == null || auditLog == null || catalogItems == null
                || totalCount < 0 || balanceCents < 0) {
            throw new AssertionError("Order state inconsistent");
        }
    }

    @Then("the receipt includes {sku}")
    public void receipt(String sku) {
        if (sku.isBlank()) {
            throw new AssertionError("Missing SKU");
        }
    }

    private static void validateJsonObjectOrArray(String raw) {
        int[] index = {skipWhitespace(raw, 0)};
        if (index[0] >= raw.length()) {
            throw new IllegalArgumentException("Empty JSON DocString");
        }
        parseJsonValue(raw, index);
        int end = skipWhitespace(raw, index[0]);
        if (end != raw.length()) {
            throw new IllegalArgumentException("Unexpected trailing JSON content at index " + end);
        }
    }

    private static void parseJsonValue(String raw, int[] index) {
        int pos = skipWhitespace(raw, index[0]);
        if (pos >= raw.length()) {
            throw new IllegalArgumentException("Unexpected end of JSON");
        }
        char c = raw.charAt(pos);
        switch (c) {
            case '{' -> {
                pos = skipWhitespace(raw, pos + 1);
                if (pos < raw.length() && raw.charAt(pos) == '}') {
                    index[0] = pos + 1;
                    return;
                }
                while (true) {
                    pos = skipWhitespace(raw, pos);
                    if (pos >= raw.length() || raw.charAt(pos) != '"') {
                        throw new IllegalArgumentException("Expected JSON key at index " + pos);
                    }
                    index[0] = pos;
                    parseJsonString(raw, index);
                    pos = skipWhitespace(raw, index[0]);
                    if (pos >= raw.length() || raw.charAt(pos) != ':') {
                        throw new IllegalArgumentException("Expected ':' at index " + pos);
                    }
                    index[0] = pos + 1;
                    parseJsonValue(raw, index);
                    pos = skipWhitespace(raw, index[0]);
                    if (pos >= raw.length()) {
                        throw new IllegalArgumentException("Unterminated JSON object");
                    }
                    if (raw.charAt(pos) == '}') {
                        index[0] = pos + 1;
                        return;
                    }
                    if (raw.charAt(pos) != ',') {
                        throw new IllegalArgumentException("Expected ',' or '}' at index " + pos);
                    }
                    pos++;
                }
            }
            case '[' -> {
                pos = skipWhitespace(raw, pos + 1);
                if (pos < raw.length() && raw.charAt(pos) == ']') {
                    index[0] = pos + 1;
                    return;
                }
                while (true) {
                    index[0] = pos;
                    parseJsonValue(raw, index);
                    pos = skipWhitespace(raw, index[0]);
                    if (pos >= raw.length()) {
                        throw new IllegalArgumentException("Unterminated JSON array");
                    }
                    if (raw.charAt(pos) == ']') {
                        index[0] = pos + 1;
                        return;
                    }
                    if (raw.charAt(pos) != ',') {
                        throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
                    }
                    pos++;
                }
            }
            case '"' -> {
                index[0] = pos;
                parseJsonString(raw, index);
            }
            case 't' -> expectLiteral(raw, pos, "true", index);
            case 'f' -> expectLiteral(raw, pos, "false", index);
            case 'n' -> expectLiteral(raw, pos, "null", index);
            default -> {
                if (c != '-' && (c < '0' || c > '9')) {
                    throw new IllegalArgumentException("Unexpected JSON token '" + c + "' at index " + pos);
                }
                int end = pos + 1;
                while (end < raw.length() && "0123456789.eE+-".indexOf(raw.charAt(end)) >= 0) {
                    end++;
                }
                index[0] = end;
            }
        }
    }

    private static void parseJsonString(String raw, int[] index) {
        int pos = index[0] + 1;
        while (pos < raw.length()) {
            char c = raw.charAt(pos++);
            if (c == '\\') {
                if (pos >= raw.length()) {
                    throw new IllegalArgumentException("Unterminated JSON escape");
                }
                pos++;
            } else if (c == '"') {
                index[0] = pos;
                return;
            }
        }
        throw new IllegalArgumentException("Unterminated JSON string");
    }

    private static void expectLiteral(String raw, int pos, String literal, int[] index) {
        if (!raw.startsWith(literal, pos)) {
            throw new IllegalArgumentException("Invalid JSON literal at index " + pos);
        }
        index[0] = pos + literal.length();
    }

    private static int skipWhitespace(String raw, int pos) {
        while (pos < raw.length() && Character.isWhitespace(raw.charAt(pos))) {
            pos++;
        }
        return pos;
    }
}
