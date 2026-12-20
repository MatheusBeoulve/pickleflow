// The playground editor: CodeMirror 6 driven by PickleFlow's Gherkin session, compiled to WebAssembly GC.
// The session is the only thing that understands Gherkin here: colours, problems, quick fixes, completion, hover,
// folding, indentation and table editing all come from it, as they do in the IntelliJ plugin.

import { EditorState, RangeSetBuilder, StateEffect } from "@codemirror/state";
import {
  Decoration,
  EditorView,
  ViewPlugin,
  drawSelection,
  highlightActiveLine,
  highlightActiveLineGutter,
  hoverTooltip,
  keymap,
  lineNumbers
} from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, indentLess, indentMore } from "@codemirror/commands";
import { codeFolding, foldGutter, foldKeymap, foldService, indentUnit } from "@codemirror/language";
import {
  acceptCompletion,
  autocompletion,
  closeBrackets,
  closeBracketsKeymap,
  completionKeymap,
  completionStatus,
  snippet
} from "@codemirror/autocomplete";
import { forceLinting, lintGutter, lintKeymap, linter } from "@codemirror/lint";

const INDENT = "  ";

/** Re-reads everything: sent when the session changes, as when strict tags are switched. */
const reanalyze = StateEffect.define();

// ------------------------------------------------------------------------------------------------
// The session, and what it says about a text
// ------------------------------------------------------------------------------------------------

/** Holds the current session and remembers its last analysis, which every extension of one text shares. */
class Language {
  constructor() {
    this.session = null;
    this.cache = { text: null, analysis: null };
  }

  use(session) {
    this.session = session;
    this.cache = { text: null, analysis: null };
  }

  analysis(text) {
    if (!this.session) return null;
    if (this.cache.text !== text) {
      this.cache = { text, analysis: this.session.analyze(text) };
    }
    return this.cache.analysis;
  }
}

function clamp(value, length) {
  return Math.max(0, Math.min(value, length));
}

/** Applies a session's edits, all relative to the current text, as one undoable change. */
function applyEdits(view, edits) {
  const length = view.state.doc.length;
  view.dispatch({
    changes: edits.map((e) => ({ from: clamp(e.offset, length), to: clamp(e.end, length), insert: e.replacement })),
    userEvent: "input"
  });
}

/** Replaces the text with {@code next} by changing only what differs, so the cursor and undo history stay useful. */
function replaceMinimally(view, next) {
  const current = view.state.doc.toString();
  if (current === next) return false;
  let start = 0;
  while (start < current.length && start < next.length && current[start] === next[start]) start++;
  let endCurrent = current.length;
  let endNext = next.length;
  while (endCurrent > start && endNext > start && current[endCurrent - 1] === next[endNext - 1]) {
    endCurrent--;
    endNext--;
  }
  view.dispatch({ changes: { from: start, to: endCurrent, insert: next.slice(start, endNext) }, userEvent: "input.format" });
  return true;
}

// ------------------------------------------------------------------------------------------------
// Colours
// ------------------------------------------------------------------------------------------------

function highlighting(language) {
  const build = (view) => {
    const text = view.state.doc.toString();
    const analysis = language.analysis(text);
    const builder = new RangeSetBuilder();
    if (!analysis) return builder.finish();
    const highlights = [...analysis.highlights].sort((a, b) => a.offset - b.offset || a.end - b.end);
    for (const h of highlights) {
      const from = clamp(h.offset, text.length);
      const to = clamp(h.end, text.length);
      if (to > from) builder.add(from, to, Decoration.mark({ class: "tok-" + h.kind }));
    }
    return builder.finish();
  };
  return ViewPlugin.fromClass(
    class {
      constructor(view) {
        this.decorations = build(view);
      }

      update(update) {
        if (update.docChanged || update.transactions.some((tr) => tr.effects.some((e) => e.is(reanalyze)))) {
          this.decorations = build(update.view);
        }
      }
    },
    { decorations: (plugin) => plugin.decorations }
  );
}

// ------------------------------------------------------------------------------------------------
// Problems and quick fixes
// ------------------------------------------------------------------------------------------------

function sameProblem(a, b) {
  return a.code === b.code && a.offset === b.offset && a.end === b.end;
}

/**
 * Applies {@code fix} to the text as it is now: the fix is asked for again where its problem has moved to, from the
 * diagnostic's current {@code from}, since edits made after the check would put its own offsets in the wrong place.
 */
function applyFix(language, view, fix, from) {
  if (!language.session) return;
  const current = language.session
    .quickFixes(view.state.doc.toString())
    .find((f) => f.title === fix.title && f.diagnostic.code === fix.diagnostic.code && f.diagnostic.offset === from);
  if (current) applyEdits(view, current.edits);
}

function problems(language, onProblems) {
  return linter(
    (view) => {
      const text = view.state.doc.toString();
      const analysis = language.analysis(text);
      if (!analysis) return [];
      const fixes = language.session.quickFixes(text);
      onProblems(analysis.diagnostics);
      return analysis.diagnostics.map((d) => ({
        from: clamp(d.offset, text.length),
        to: clamp(Math.max(d.end, d.offset), text.length),
        severity: d.severity === "ERROR" ? "error" : "warning",
        source: d.code,
        message: d.message,
        actions: fixes
          .filter((fix) => sameProblem(fix.diagnostic, d))
          .sort((a, b) => Number(b.preferred) - Number(a.preferred))
          .map((fix) => ({ name: fix.title, apply: (v, from) => applyFix(language, v, fix, from) }))
      }));
    },
    {
      delay: 120,
      needsRefresh: (update) => update.transactions.some((tr) => tr.effects.some((e) => e.is(reanalyze)))
    }
  );
}

// ------------------------------------------------------------------------------------------------
// Completion
// ------------------------------------------------------------------------------------------------

const COMPLETION_TYPES = {
  TAG: "type",
  ATTRIBUTE: "property",
  VALUE: "enum",
  PARAMETER: "variable",
  DIRECTIVE: "keyword",
  KEYWORD: "keyword",
  DOCSTRING_TYPE: "text",
  STEP: "function"
};

/** A snippet template for {@code insertText} whose tab stops become fields, numbered in order. */
function template(insertText, tabStops) {
  const literal = (s) => s.replace(/[{}]/g, (brace) => "\\" + brace);
  const stops = [...tabStops].sort((a, b) => a.offset - b.offset);
  let out = "";
  let cursor = 0;
  stops.forEach((stop, index) => {
    out += literal(insertText.slice(cursor, stop.offset));
    const shown = (insertText.slice(stop.offset, stop.end) || stop.name).replace(/[{}]/g, "");
    out += "${" + (index + 1) + ":" + shown + "}";
    cursor = stop.end;
  });
  return out + literal(insertText.slice(cursor));
}

function completionOption(item) {
  const info = [item.detail, item.documentation].filter(Boolean).join("\n\n");
  return {
    label: item.label,
    detail: item.tail || undefined,
    info: info || undefined,
    type: COMPLETION_TYPES[item.kind] ?? "text",
    deprecated: item.deprecated,
    apply: (view, completion, _from, to) => {
      const from = item.offset;
      const end = Math.max(item.end, to);
      if (item.tabStops.length > 0) {
        snippet(template(item.insertText, item.tabStops))(view, completion, from, end);
      } else {
        view.dispatch({
          changes: { from, to: end, insert: item.insertText },
          selection: { anchor: from + item.insertText.length },
          userEvent: "input.complete"
        });
      }
    }
  };
}

function completion(language) {
  return autocompletion({
    override: [
      (context) => {
        if (!language.session) return null;
        const before = context.state.sliceDoc(context.state.doc.lineAt(context.pos).from, context.pos);
        const word = context.matchBefore(/[@#<]?[\w.-]*/);
        const typing = word && word.to > word.from;
        if (!context.explicit && !typing && !/[(,=]\s*$/.test(before)) return null;
        const items = language.session.complete(context.state.doc.toString(), context.pos);
        if (items.length === 0) return null;
        return {
          from: Math.min(...items.map((i) => i.offset)),
          options: items.map(completionOption),
          filter: false
        };
      }
    ],
    icons: false,
    defaultKeymap: true
  });
}

// ------------------------------------------------------------------------------------------------
// Hover
// ------------------------------------------------------------------------------------------------

function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text) node.textContent = text;
  return node;
}

function hover(language) {
  return hoverTooltip((view, pos) => {
    if (!language.session) return null;
    const info = language.session.hover(view.state.doc.toString(), pos);
    if (!info) return null;
    return {
      pos: info.offset,
      end: info.end,
      above: true,
      create() {
        const dom = element("div", "pg-hover");
        dom.append(element("div", "pg-hover-title", info.title));
        if (info.signature) dom.append(element("code", "pg-hover-signature", info.signature));
        if (info.description) dom.append(element("p", "pg-hover-text", info.description));
        if (info.deprecated) {
          dom.append(element("p", "pg-hover-deprecated", "Deprecated" + (info.deprecatedReason ? ": " + info.deprecatedReason : "")));
        }
        return { dom };
      }
    };
  });
}

// ------------------------------------------------------------------------------------------------
// Folding, indentation and tables
// ------------------------------------------------------------------------------------------------

function folding(language) {
  return foldService.of((state, lineStart, lineEnd) => {
    const analysis = language.analysis(state.doc.toString());
    if (!analysis) return null;
    const line = state.doc.lineAt(lineStart).number;
    const fold = analysis.outline.folds.find((f) => f.startLine === line && f.endLine > line);
    if (!fold) return null;
    const end = state.doc.line(Math.min(fold.endLine, state.doc.lines)).to;
    return end > lineEnd ? { from: lineEnd, to: end } : null;
  });
}

/** Enter: a new line indented where Gherkin expects the next one. */
function newline(language) {
  return (view) => {
    if (!language.session || completionStatus(view.state) === "active") return false;
    const { state } = view;
    const range = state.selection.main;
    const line = state.doc.lineAt(range.from);
    const level = language.session.indentAfter(state.doc.toString(), line.number);
    const insert = "\n" + INDENT.repeat(Math.max(0, level));
    view.dispatch(
      state.update(state.replaceSelection(insert), { scrollIntoView: true, userEvent: "input" })
    );
    return true;
  };
}

/** {@code edit} narrowed to the characters it changes, so positions around and inside it map precisely. */
function narrowed(text, edit) {
  const old = text.slice(edit.offset, edit.end);
  const next = edit.replacement;
  let start = 0;
  while (start < old.length && start < next.length && old[start] === next[start]) start++;
  let endOld = old.length;
  let endNext = next.length;
  while (endOld > start && endNext > start && old[endOld - 1] === next[endNext - 1]) {
    endOld--;
    endNext--;
  }
  return { from: edit.offset + start, to: edit.offset + endOld, insert: next.slice(start, endNext) };
}

/**
 * {@code edit} as the spaces it inserts and removes, when that is all it does, as aligning a table is: every cell keeps
 * a position of its own, so the cursor and the cell to select map exactly. Otherwise it is the narrowed edit.
 */
function spacing(text, edit) {
  const old = text.slice(edit.offset, edit.end);
  const next = edit.replacement;
  const changes = [];
  let i = 0;
  let j = 0;
  while (i < old.length || j < next.length) {
    if (i < old.length && j < next.length && old[i] === next[j]) {
      i++;
      j++;
    } else if (j < next.length && next[j] === " ") {
      changes.push({ from: edit.offset + i, insert: " " });
      j++;
    } else if (i < old.length && old[i] === " ") {
      changes.push({ from: edit.offset + i, to: edit.offset + i + 1 });
      i++;
    } else {
      return [narrowed(text, edit)];
    }
  }
  return changes;
}

/** Tab and Shift-Tab in a table: align the table, then select the next or previous cell. */
function tableCell(language, forward) {
  return (view) => {
    if (!language.session || completionStatus(view.state) === "active") return false;
    const session = language.session;
    const position = view.state.selection.main.head;
    const text = view.state.doc.toString();
    const format = session.formatTableAt(text, position);
    if (!format) return false; // not in a table
    const target = forward ? session.nextTableCell(text, position) : session.previousTableCell(text, position);
    const changes = view.state.changes(spacing(text, format));
    if (!target) {
      // at the table's last (or first) cell: align it and stay
      view.dispatch({ changes, userEvent: "input" });
      return true;
    }
    // the cell moves with the alignment: its start after any padding put before it, its end before any after it
    const from = changes.mapPos(target.offset, 1);
    const to = Math.max(from, changes.mapPos(target.end, -1));
    view.dispatch({ changes, selection: { anchor: from, head: to }, scrollIntoView: true, userEvent: "input" });
    return true;
  };
}

/** Applies the preferred quick fix of a problem at the cursor, as an IDE's quick-fix key does. */
function quickFix(language) {
  return (view) => {
    if (!language.session) return false;
    const head = view.state.selection.main.head;
    const fixes = language.session
      .quickFixes(view.state.doc.toString())
      .filter((fix) => fix.diagnostic.offset <= head && head <= Math.max(fix.diagnostic.end, fix.diagnostic.offset))
      .sort((a, b) => Number(b.preferred) - Number(a.preferred));
    if (fixes.length === 0) return false;
    applyEdits(view, fixes[0].edits);
    return true;
  };
}

/** Formats the whole text, keeping what did not change. */
export function formatCommand(language) {
  return (view) => {
    if (!language.session) return false;
    replaceMinimally(view, language.session.format(view.state.doc.toString(), { preserveLineSeparator: true }));
    return true;
  };
}

// ------------------------------------------------------------------------------------------------
// Look
// ------------------------------------------------------------------------------------------------

/** The feature editor's size; the query editor is one compact line. */
const featureLayout = EditorView.theme({
  "&": { fontSize: "0.86rem", height: "100%" },
  ".cm-content": { padding: "14px 0" }
});

const queryLayout = EditorView.theme({
  "&": { fontSize: "0.84rem" },
  ".cm-content": { padding: "6px 0" },
  ".cm-line": { padding: "0 12px" },
  ".cm-scroller": { overflow: "hidden", lineHeight: "1.5" }
});

const editorTheme = EditorView.theme(
  {
    "&": {
      color: "#EEE8FA",
      backgroundColor: "var(--code-bg)"
    },
    ".cm-scroller": { fontFamily: "var(--font-mono)", lineHeight: "1.65" },
    ".cm-content": { caretColor: "#C4A8FF" },
    ".cm-cursor, .cm-dropCursor": { borderLeftColor: "#C4A8FF", borderLeftWidth: "2px" },
    "&.cm-focused .cm-selectionBackground, .cm-selectionBackground, .cm-content ::selection": {
      backgroundColor: "rgba(165, 123, 255, 0.28)"
    },
    ".cm-activeLine": { backgroundColor: "rgba(238, 232, 250, 0.04)" },
    ".cm-gutters": { backgroundColor: "var(--code-bg)", color: "#5E517A", border: "none" },
    ".cm-activeLineGutter": { backgroundColor: "transparent", color: "#B9ADCF" },
    ".cm-foldGutter .cm-gutterElement": { color: "#7A6C96", cursor: "pointer" },
    ".cm-foldPlaceholder": { backgroundColor: "rgba(165, 123, 255, 0.2)", border: "none", color: "#D4BEFF" },
    ".cm-tooltip": {
      backgroundColor: "#1F1138",
      border: "1px solid #3A2A5C",
      borderRadius: "8px",
      color: "#EEE8FA",
      boxShadow: "0 12px 32px rgba(0, 0, 0, 0.35)",
      overflow: "hidden"
    },
    ".cm-tooltip-autocomplete > ul": { fontFamily: "var(--font-mono)", fontSize: "0.82rem", maxHeight: "16em" },
    ".cm-tooltip-autocomplete > ul > li": { padding: "4px 10px !important" },
    ".cm-tooltip-autocomplete > ul > li[aria-selected]": { backgroundColor: "#6600CC", color: "#FFFFFF" },
    ".cm-completionDetail": { color: "#A799C2", fontStyle: "normal", marginLeft: "0.8em" },
    ".cm-completionInfo": { padding: "8px 12px", maxWidth: "320px", whiteSpace: "pre-wrap", fontSize: "0.82rem" },
    ".cm-diagnostic": { padding: "6px 10px", fontSize: "0.84rem" },
    ".cm-diagnostic-error": { borderLeftColor: "#F07C7C" },
    ".cm-diagnostic-warning": { borderLeftColor: "#E0A44A" },
    ".cm-diagnosticSource": { color: "#8E82A6", fontSize: "0.75rem" },
    ".cm-diagnosticAction": {
      backgroundColor: "#6600CC",
      borderRadius: "5px",
      padding: "2px 8px",
      font: "inherit",
      fontSize: "0.78rem"
    },
    ".cm-lintRange-error": {
      backgroundImage: "none",
      textDecoration: "underline wavy #F07C7C",
      textDecorationSkipInk: "none",
      textUnderlineOffset: "3px"
    },
    ".cm-lintRange-warning": {
      backgroundImage: "none",
      textDecoration: "underline wavy #E0A44A",
      textDecorationSkipInk: "none",
      textUnderlineOffset: "3px"
    },
    ".cm-lint-marker": { width: "0.8em", height: "0.8em" }
  },
  { dark: true }
);

// ------------------------------------------------------------------------------------------------
// The editors
// ------------------------------------------------------------------------------------------------

/**
 * The feature editor.
 *
 * @param parent      where it goes
 * @param doc         its first text
 * @param language    the session it asks
 * @param onProblems  told the diagnostics each time they are read
 * @param onChange    told each change of the text or of the cursor
 */
export function featureEditor({ parent, doc, language, onProblems, onChange }) {
  const format = formatCommand(language);
  return new EditorView({
    parent,
    state: EditorState.create({
      doc,
      extensions: [
        lineNumbers(),
        highlightActiveLineGutter(),
        foldGutter({
          openText: "▾",
          closedText: "▸",
          foldingChanged: (update) => update.transactions.some((tr) => tr.effects.some((e) => e.is(reanalyze)))
        }),
        codeFolding(),
        folding(language),
        history(),
        drawSelection(),
        highlightActiveLine(),
        closeBrackets(),
        indentUnit.of(INDENT),
        EditorState.tabSize.of(2),
        highlighting(language),
        problems(language, onProblems),
        lintGutter(),
        completion(language),
        hover(language),
        keymap.of([
          { key: "Enter", run: newline(language) },
          { key: "Tab", run: (view) => acceptCompletion(view) || tableCell(language, true)(view) || indentMore(view) },
          { key: "Shift-Tab", run: (view) => tableCell(language, false)(view) || indentLess(view) },
          { key: "Shift-Alt-f", run: format, preventDefault: true },
          { key: "Mod-Alt-l", run: format, preventDefault: true },
          { key: "Mod-.", run: quickFix(language), preventDefault: true },
          ...closeBracketsKeymap,
          ...completionKeymap,
          ...lintKeymap,
          ...foldKeymap,
          ...historyKeymap,
          ...defaultKeymap
        ]),
        EditorView.updateListener.of((update) => {
          if (update.docChanged || update.selectionSet) onChange(update.view);
        }),
        EditorView.contentAttributes.of({ "aria-label": "Feature file", spellcheck: "false", autocorrect: "off", autocapitalize: "off" }),
        editorTheme,
        featureLayout
      ]
    })
  });
}

/** Tells the editor its session changed, so it reads everything again. */
export function refresh(view) {
  view.dispatch({ effects: reanalyze.of(null) });
  forceLinting(view);
}

/** The one-line query editor: completion and problems from the session's query analysis. */
export function queryEditor({ parent, doc, language, onChange }) {
  const queryProblems = linter(
    (view) => {
      if (!language.session) return [];
      const text = view.state.doc.toString();
      return language.session.analyzeQuery(text).issues.map((issue) => ({
        from: clamp(issue.offset, text.length),
        to: clamp(Math.max(issue.end, issue.offset), text.length),
        severity: issue.severity === "ERROR" ? "error" : "warning",
        message: issue.message
      }));
    },
    {
      delay: 120,
      needsRefresh: (update) => update.transactions.some((tr) => tr.effects.some((e) => e.is(reanalyze)))
    }
  );
  const queryColours = ViewPlugin.fromClass(
    class {
      constructor(view) {
        this.decorations = this.build(view);
      }

      build(view) {
        const builder = new RangeSetBuilder();
        if (!language.session) return builder.finish();
        const text = view.state.doc.toString();
        const highlights = [...language.session.analyzeQuery(text).highlights].sort((a, b) => a.offset - b.offset);
        for (const h of highlights) {
          const from = clamp(h.offset, text.length);
          const to = clamp(h.end, text.length);
          if (to > from) builder.add(from, to, Decoration.mark({ class: "q-" + h.kind }));
        }
        return builder.finish();
      }

      update(update) {
        if (update.docChanged || update.transactions.some((tr) => tr.effects.some((e) => e.is(reanalyze)))) {
          this.decorations = this.build(update.view);
        }
      }
    },
    { decorations: (plugin) => plugin.decorations }
  );
  return new EditorView({
    parent,
    state: EditorState.create({
      doc,
      extensions: [
        // one line: a typed or pasted line break is dropped
        EditorState.transactionFilter.of((tr) => (tr.newDoc.lines > 1 ? [] : tr)),
        history(),
        drawSelection(),
        closeBrackets(),
        queryColours,
        queryProblems,
        autocompletion({
          override: [
            (context) => {
              if (!language.session) return null;
              const items = language.session.completeQuery(context.state.doc.toString(), context.pos);
              if (items.length === 0) return null;
              return {
                from: Math.min(...items.map((i) => i.offset)),
                filter: false,
                options: items.map((item) => ({
                  label: item.label,
                  detail: item.detail || undefined,
                  info: item.documentation || undefined,
                  apply: (view, _completion, _from, to) =>
                    view.dispatch({
                      changes: { from: item.offset, to: Math.max(item.end, to), insert: item.insertText },
                      selection: { anchor: item.offset + item.insertText.length },
                      userEvent: "input.complete"
                    })
                }))
              };
            }
          ],
          icons: false
        }),
        keymap.of([...closeBracketsKeymap, ...completionKeymap, ...historyKeymap, ...defaultKeymap]),
        EditorView.updateListener.of((update) => {
          if (update.docChanged) onChange(update.view);
        }),
        EditorView.contentAttributes.of({ "aria-label": "Tag query", spellcheck: "false", autocorrect: "off", autocapitalize: "off" }),
        editorTheme,
        queryLayout
      ]
    })
  });
}

export { Language, reanalyze };
