package io.pickleflow.it.polyglot.groovy

import io.pickleflow.gherkin.model.DataTable
import io.pickleflow.glue.annotation.api.Around
import io.pickleflow.glue.annotation.api.DataTableType
import io.pickleflow.glue.annotation.api.DocStringType
import io.pickleflow.glue.annotation.api.Given
import io.pickleflow.glue.annotation.api.Observer
import io.pickleflow.glue.annotation.api.ParameterType
import io.pickleflow.glue.annotation.api.Then
import io.pickleflow.glue.annotation.api.When
import io.pickleflow.glue.annotation.api.Where
import io.pickleflow.platform.api.Completed
import io.pickleflow.platform.api.Execution

import java.util.concurrent.atomic.AtomicInteger

class GroovySteps {

    static final AtomicInteger HOOK_CALLS = new AtomicInteger()
    static final AtomicInteger OBSERVED = new AtomicInteger()

    static class GroovyAmount {
        final BigDecimal value
        final String code

        GroovyAmount(BigDecimal value, String code) {
            this.value = value
            this.code = code
        }

        boolean equals(Object o) {
            return o instanceof GroovyAmount && o.value == this.value && o.code == this.code
        }

        int hashCode() {
            return Objects.hash(value, code)
        }
    }

    static class GroovyNote {
        final String content

        GroovyNote(String content) {
            this.content = content
        }
    }

    private GroovyAmount amount = new GroovyAmount(BigDecimal.ZERO, 'USD')
    private List<Map<String, String>> rows = []
    private GroovyNote note = new GroovyNote('')

    @ParameterType(value = '{gmoney}', regexps = '([0-9]+\\.[0-9]{2}) ([A-Z]{3})', valueGroup = 0)
    GroovyAmount parseMoney(String raw) {
        def parts = raw.split(' ', 2)
        return new GroovyAmount(new BigDecimal(parts[0]), parts[1])
    }

    @DataTableType
    List<Map<String, String>> toRows(DataTable table) {
        return table.asMaps().collect { row -> [name: row['name'], count: row['count']] }
    }

    @DocStringType(['yaml', 'yml'])
    GroovyNote toNote(String body) {
        return new GroovyNote(body.trim())
    }

    @Around(scope = 'scenario', order = 1)
    @Where('@gv-hook')
    void aroundScenario(Execution execution) throws Throwable {
        HOOK_CALLS.incrementAndGet()
        execution.proceed()
    }

    @Observer(order = 1)
    static void observe(Completed completed) {
        if (completed.node().descriptor().kind().name() == 'SCENARIO') {
            OBSERVED.incrementAndGet()
        }
    }

    @Given('a Groovy ledger with {gmoney}')
    void ledger(GroovyAmount initial) {
        this.amount = initial
    }

    @When('Groovy loads entries:')
    void loadEntries(List<Map<String, String>> entries) {
        this.rows = entries
    }

    @When('Groovy reads config:')
    void readConfig(GroovyNote config) {
        this.note = config
    }

    @Then('Groovy ledger equals {gmoney} with {int} entries and config {string}')
    void verify(GroovyAmount expected, int count, String expectedConfig) {
        assert amount == expected
        assert rows.size() == count
        assert note.content == expectedConfig
        assert HOOK_CALLS.get() >= 1
    }
}
