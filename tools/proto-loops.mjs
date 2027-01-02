// proto-loops.mjs - the simple-loops plan's step 0: prototype on text, before any
// compiler change. Every bench port is transpiled once (medium size), the goto-form
// loops in the generated C++ are rewritten into `for` form, both versions are built
// with the bench's flags and timed interleaved. /Qvec-report:2 records MSVC's
// vectorizer verdict per row.
//
//   bun tools/proto-loops.mjs                 # all ports, medium, 5 reps
//   bun tools/proto-loops.mjs --filter sum --filter blur
//   bun tools/proto-loops.mjs --reps 7
//
// Gate (impl_specs/simple-loops-plan.md): at least three rows gain 5% or more and
// none loses; otherwise stop with the table.

import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import * as path from "node:path";
import { developerEnv, fail as failTool, hostArch, whichCl } from "./msvc.mjs";

const TOOL = "proto-loops";
const fail = (message) => failTool(TOOL, message);
const REPO = path.resolve(import.meta.dir, "..");
const BENCH = path.join(REPO, "bench");
const WORK = path.join(BENCH, ".work", "proto-loops");

const SIZES = { small: 0, medium: 1, large: 2 };
const N = {
    sum: [1000000, 16000000, 128000000],
    push: [1000000, 16000000, 64000000],
    strlist: [200000, 2000000, 8000000],
    records: [500000, 4000000, 16000000],
    tree: [16, 20, 24],
    interp: [16, 20, 24],
    graph: [100000, 500000, 2000000],
    words: [500000, 4000000, 16000000],
    particles: [100000, 1000000, 4000000],
    sexp: [20000, 100000, 300000],
    lru: [2000000, 8000000, 32000000],
    scene: [12, 14, 16],
    calc: [100000, 400000, 1600000],
    bintrees: [15, 17, 19],
    respond: [100000, 400000, 1600000],
    blur: [1024, 2048, 8192],
};
const ALL = Object.keys(N);

// --- cli ----------------------------------------------------------------------

function parseArgs(argv) {
    const opts = { filters: [], reps: 5, size: "medium", keep: false };
    const value = (i) => {
        if (i + 1 >= argv.length) fail(`missing value for ${argv[i]}`);
        return argv[i + 1];
    };
    for (let i = 0; i < argv.length; i++) {
        switch (argv[i]) {
            case "--filter": opts.filters.push(value(i)); i++; break;
            case "--reps": opts.reps = Number(value(i)); i++; break;
            case "--size": opts.size = value(i); i++; break;
            case "--keep": opts.keep = true; break;
            default: fail(`unknown option '${argv[i]}'`);
        }
    }
    if (!(opts.size in SIZES)) fail(`unknown size '${opts.size}'`);
    if (!Number.isFinite(opts.reps) || opts.reps < 1) fail("--reps wants a count");
    return opts;
}

// --- process plumbing (same rough edges run.js works around) ------------------

const BLOCKED = "was blocked by";

function runProcess(command, options = {}) {
    const started = performance.now();
    let proc = null;
    for (let attempt = 0; attempt < 8; attempt++) {
        Bun.sleepSync(attempt === 0 ? 0 : 1000 * attempt);
        try {
            proc = Bun.spawnSync(["cmd.exe", "/d", "/c", ...command], {
                cwd: options.cwd ?? REPO,
                env: options.env,
                stdout: "pipe",
                stderr: "pipe",
            });
        } catch (error) {
            if (attempt === 7) fail(`spawn failed repeatedly: ${command.join(" ")}\n${error.message}`);
            continue;
        }
        const text = proc.stdout.toString() + proc.stderr.toString();
        const blocked = text.includes(BLOCKED)
            || ((proc.exitCode === 199 || proc.exitCode === 5 || proc.exitCode === 125 || proc.exitCode === 126)
                && proc.stdout.toString().length === 0 && proc.stderr.toString().length === 0);
        if (blocked) {
            if (attempt === 7) fail(`blocked by policy repeatedly: ${command.join(" ")}\n${text}`);
            continue;
        }
        break;
    }
    const ms = performance.now() - started;
    return {
        exit: proc.exitCode ?? 1,
        stdout: proc.stdout.toString(),
        stderr: proc.stderr.toString(),
        ms,
    };
}

// --- the sizes and the transpile ----------------------------------------------

function writeSized(src, dst, n) {
    const lines = readFileSync(src, "utf8").split(/\r?\n/);
    let hit = false;
    const out = lines.map((line) => {
        const match = line.match(/^(\s*val\s+\w+:\s*Int\s*=\s*)(\d+)(\s*\/\/ BENCH_N.*)$/);
        if (!match) return line;
        hit = true;
        return `${match[1]}${n}${match[3]}`;
    });
    if (!hit) fail(`no '// BENCH_N' line in ${src}`);
    mkdirSync(path.dirname(dst), { recursive: true });
    writeFileSync(dst, out.join("\n"));
}

function transpile(name, n, work) {
    const src = path.join(work, "src");
    mkdirSync(src, { recursive: true });
    writeSized(path.join(BENCH, "simse", name, "src", "main.kt"), path.join(src, "main.kt"), n);
    const outCpp = path.join(work, "out.cpp");
    const result = runProcess([
        path.join(REPO, "simse.exe"),
        "--root", src, "--root", path.join(BENCH, "simse", "kit"),
        "--module", path.join(REPO, "modules", "unsafe"),
        "-o", outCpp,
    ]);
    if (result.exit !== 0) fail(`transpile failed for ${name}: ${result.stderr || result.stdout}`);
    return outCpp;
}

// --- the goto -> for rewriter --------------------------------------------------
//
// Only the three shapes the plan names, each recognized off the emitted text with
// the label names the emitted form gives:
//   1. counter walk:  `i = k; L:; test; if (!(test)) goto X; body; i = i + 1; goto L; X:;`
//                     (test = `i <op> bound`, bound a literal or a name)
//   2. range walk:    the for-walk's derived-counter shape with the index read
//                     nowhere but the sum - printed with the index in the header
//   3. pointer walk:  `p = arr.ptr; ...; if (!(p == end)) { *p; ++p; }` - tried, but
//                     the emitted index form is what the corpus has; kept as a hook.
//
// Anything not recognized is left alone; a rewritten file is compiled and its
// output must match the original row exactly, or the row is dropped.

// The loop-header family is recognized inline (see tryRewrite); this table is the
// shape it reads off, for the record:
//   LABEL:;
//   [testTemp = test;]
//   if (!(test)) goto EXIT;
const HEADER = /^(\s*)([A-Za-z_]\w*):\;\s*\r?\n((?:\s*[\w<>:\s]+\s*=\s*[^\n;]+;\s*\r?\n)*)\s*if\s*\(\s*!\(([^)]*)\)\s*\)\s*goto\s+([A-Za-z_]\w*);\s*\r?\n/;
void HEADER;

function findLoops(text) {
    // Collect label definitions and `goto` targets so only single-entry, single-exit
    // loops are touched.
    const lines = text.split("\n");
    const labelDefs = new Map();
    for (let i = 0; i < lines.length; i++) {
        const m = lines[i].match(/^(\s*)([A-Za-z_]\w*):\;(.*)$/);
        if (m) labelDefs.set(m[2], { line: i, indent: m[1], rest: m[3] });
    }
    const jumpers = new Map(); // label -> count of `goto label;`
    for (const line of lines) {
        for (const m of line.matchAll(/\bgoto\s+([A-Za-z_]\w*);\s*(?:\/\/.*)?$/g)) {
            jumpers.set(m[1], (jumpers.get(m[1]) || 0) + 1);
        }
    }
    const loops = [];
    for (const [label, def] of labelDefs) {
        if (def.rest.trim() !== "") continue; // code on the label line: not a plain header
        // The candidate header: optional test temps, then the exit jump - and exactly
        // one goto in the block (the exit), nothing else jumping out.
        let gotExit = null;
        let gotos = 0;
        for (let j = def.line + 1; j < def.line + 6 && j < lines.length; j++) {
            const l = lines[j];
            if (l.trim() === "") continue;
            const gm = l.match(/\bgoto\s+([A-Za-z_]\w*);\s*$/);
            if (gm) {
                gotos++;
                if (!gotExit) gotExit = gm[1];
                continue;
            }
            // Derived counters: `iw = iw + 1; p = from + iw;` count as header body.
            if (/^\s*[A-Za-z_]\w*\s*=\s*[^;=]+;\s*$/.test(l)) continue;
            break; // any other statement: not a header
        }
        if (gotos !== 1 || !gotExit) continue;
        loops.push({ label, def, exit: gotExit });
    }
    return { labelDefs, jumpers, loops, lines };
}

// Match one candidate loop: returns the rewrite, or null.
function tryRewrite(lines, loop, labelDefs, jumpers) {
    const { label, def, exit } = loop;
    const start = def.line;
    // One entry, one exit (structurally, within the loop's extent).
    if (label === exit) return null;

    // --- Scan the loop extent: from `start` to the first label after the back-jump. ---
    // Walk forward to find the back-jump (`goto label;`) and the exit jump.
    let headerJump = -1;
    let testTemp = null;
    let back = -1;
    let latch = -1;
    let latchSign = "+";
    let derivedCounter = null;

    // First, find the header's exit jump: after the label, optional test temps, then
    // `if (!(test)) goto exit;`
    let cursor = start + 1;
    let headerAssigns = 0;
    const headerWork = [];
    for (;;) {
        if (cursor >= lines.length) return null;
        const line = lines[cursor];
        const t = line.match(/^(\s*)([A-Za-z_]\w*)\s*=\s*([^;=]+);\s*$/);
        const cond = line.match(/^(\s*)if\s*\(\s*!\(\s*([^)]+)\s*\)\s*\)\s*goto\s+([A-Za-z_]\w*);\s*$/);
        if (cond) {
            if (cond[3] !== exit) return null;
            headerJump = cursor;
            cursor++;
            break;
        }
        if (t) {
            // The test temp is the assignment whose right side is a comparison; anything
            // else in the header is the for-walk's own work (`iw = iw + 1`,
            // `p = from + iw`), which the rewrite drops or folds, never prints.
            if (!testTemp && /[<>]=?|!=|==/.test(t[3])) testTemp = { line: cursor, name: t[2], expr: t[3].trim() };
            else if (!testTemp || testTemp.line !== cursor) headerWork.push({ line: cursor, text: line.trim() });
            if (++headerAssigns > 4) return null;
            cursor++;
            continue;
        }
        return null; // not a simple header
    }

    const test = testTemp ? testTemp.expr : lines[headerJump].match(/!\(([^)]+)\)/)[1].trim();
    const cm = test.match(/^([A-Za-z_]\w*)\s*([<>]=?|!=)\s*(\d+|[A-Za-z_][\w.]*(?:\s*[+-]\s*\d+)?)$/);
    if (!cm) return null;
    const counter = cm[1];
    const op = cm[2];
    const bound = cm[3].replace(/\s+/g, "");

    // A pre-incremented counter (the for-walk's): `c = c + 1;` in the header, `c = k`
    // before the label. The for starts at k + 1 and steps at the bottom.
    let preInc = -1;
    for (let k = start + 1; k < headerJump; k++) {
        if (new RegExp(`^\\s*${counter}\\s*=\\s*${counter}\\s*([+-])\\s*1;\\s*$`).test(lines[k])) preInc = k;
    }

    // Now scan forward from headerJump+1 to find the back-jump, latch, and any
    // derived-counter pattern. Stop at the next label (the loop's extent ends).
    for (let j = headerJump + 1; j < lines.length; j++) {
        const l = lines[j];
        if (/^\s*[A-Za-z_]\w*\s*:\;/.test(l)) break; // next label: extent ends
        // Latch: `counter = counter + 1;`
        const sm = l.match(new RegExp(`^\\s*${counter}\\s*=\\s*${counter}\\s*([+-])\\s*1;\\s*$`));
        if (sm) { latch = j; latchSign = sm[1]; }
        // Derived counter latch: `iw = iw + 1;` (the for-walk's index)
        const dm = l.match(/^\s*([A-Za-z_]\w*)\s*=\s*\1\s*\+\s*1;\s*$/);
        if (dm && !derivedCounter) {
            const index = dm[1];
            // Look for the sum line: `sum = <from> + index;` within the next few lines.
            let sumLine = -1, sumVar = null, sumFrom = "";
            for (let k = j + 1; k <= Math.min(j + 3, lines.length - 1); k++) {
                const sm2 = lines[k].match(new RegExp(`^\\s*([A-Za-z_]\\w*)\\s*=\\s*([^+]+?)\\+\\s*${index}\\s*;\\s*$`));
                if (sm2) { sumLine = k; sumVar = sm2[1]; sumFrom = sm2[2].trim(); break; }
            }
            if (sumLine >= 0) {
                // Check `index` is read nowhere else in the body (headerJump+1 .. j-1 and j+1 .. latch-1).
                let clean = true;
                for (let k = headerJump + 1; k < j; k++) {
                    if (new RegExp(`\\b${index}\\b`).test(lines[k])) { clean = false; break; }
                }
                if (clean) {
                    for (let k = sumLine + 1; k < (latch >= 0 ? latch : lines.length); k++) {
                        if (new RegExp(`\\b${index}\\b`).test(lines[k])) { clean = false; break; }
                    }
                }
                if (clean) {
                    derivedCounter = { index, sum: sumVar, sumLine, from: sumFrom, counter };
                    latch = j; // the derived-counter step IS the latch
                }
            }
        }
        // Back-jump: `goto label;`
        if (new RegExp(`^\\s*goto\\s+${label};`).test(l)) {
            back = j;
            break;
        }
    }
    if (back < 0) return null; // no back-jump found
    // The step is either the bottom latch or the header's pre-increment; without either,
    // it is not a counter walk.
    if (latch < 0 && preInc < 0 && !derivedCounter) return null;
    // A bottom latch is the body's last statement: a step anywhere earlier (a
    // decrement-first loop) is not this shape, and taking it as the latch would splice
    // the rest of the body away.
    if (latch >= 0 && latch !== back - 1) return null;
    // One back edge: a second `goto` to the header is a continue, which the splice would
    // mistake for the latch and orphan.
    if ((jumpers.get(label) ?? 0) !== 1) return null;
    // Header work hoists above the for: refused when it reads the counter (the for-walk's
    // `p = from + iw` - the step folds the counter it needs) or when the body writes
    // anything it reads (then re-reading it every iteration is not the same as reading it
    // once).
    const bodyWrites = new Set();
    for (let k = headerJump + 1; k < back; k++) {
        for (const wm of lines[k].matchAll(/^\s*([A-Za-z_]\w*)\s*=[^=]/g)) bodyWrites.add(wm[1]);
        for (const wm of lines[k].matchAll(/\b([A-Za-z_]\w*)(\+\+|--)/g)) bodyWrites.add(wm[1]);
    }
    for (const hw of headerWork) {
        if (new RegExp(`\\b${counter}\\b`).test(hw.text)) return null;
        const reads = hw.text.match(/[A-Za-z_]\w*/g) ?? [];
        for (const r of reads) {
            if (bodyWrites.has(r)) return null;
        }
    }
    // The body holds no label: a nested loop's header (or any other) inside the range
    // would be spliced away with the goto-form plumbing it belongs to, leaving whatever
    // still jumps to it dangling.
    for (const [, def2] of labelDefs) {
        if (def2.line > start && def2.line < back) return null;
    }

    // Find the init: the last write to the counter (or index for derived) before the label.
    let init = -1;
    if (derivedCounter) {
        for (let k = start - 1; k >= 0; k--) {
            const m = lines[k].match(new RegExp(`^\\s*${derivedCounter.index}\\s*=\\s*(-?\\d+);\\s*$`));
            if (m) { init = k; break; }
            if (/^\s*[A-Za-z_]\w*:\;/.test(lines[k])) break;
        }
    } else {
        for (let k = start - 1; k >= 0; k--) {
            const m = lines[k].match(new RegExp(`^\\s*${counter}\\s*=\\s*([^;]+);\\s*$`));
            if (m) { init = k; break; }
            if (/^\s*[A-Za-z_]\w*:\;/.test(lines[k])) break;
        }
    }
    if (init < 0) return null;

    // The exit label exists somewhere (the old jump said so): right after the back-jump
    // for a function-level loop, or above it - the enclosing loop's header, for a walk
    // nested in one. The rewrite drops the jump and closes the for with a goto to the
    // label unless the label is the very next line.
    let exitLine = -1;
    for (let k = 0; k < lines.length && exitLine < 0; k++) {
        if (new RegExp(`^\\s*${exit}\\s*:\\;`).test(lines[k])) exitLine = k;
    }
    if (exitLine < 0) return null;

    return {
        init,
        header: start,
        body: [headerJump + 1, latch >= 0 ? latch : back],
        latch: latch >= 0 ? latch : back,
        back,
        exit: exitLine,
        exitName: exit,
        exitAdjacent: exitLine === back + 1,
        counter,
        sign: latchSign,
        derived: derivedCounter,
        headerWork,
        cond: `${counter} ${op} ${bound}`,
        preInc,
    };
}

// Apply rewrites bottom-up so line numbers hold. Only loops whose body contains no
// label (a nested loop is left alone) are rewritten. Labels are function-scoped in
// the emitted file (every function restarts at `L1:`), so the scan runs per
// top-level function, not over the whole amalgamation.
function countBraces(line) {
    const stripped = line
        .replace(/\/\/.*$/, "")
        .replace(/"(\\.|[^"\\])*"/g, "''")
        .replace(/'(\\.|[^'\\])*'/g, "''");
    let d = 0;
    for (const ch of stripped) {
        if (ch === "{") d++;
        else if (ch === "}") d--;
    }
    return d;
}

function splitFunctions(lines) {
    const chunks = [];
    let i = 0;
    while (i < lines.length) {
        const line = lines[i];
        // A top-level construct opening its brace: `void foo(...) {`, `struct S {`.
        if (/^\S[^\n]*\{\s*$/.test(line) && !/;\s*$/.test(line)) {
            let depth = 0;
            let j = i;
            for (; j < lines.length; j++) {
                depth += countBraces(lines[j]);
                if (j > i && depth <= 0) break;
            }
            chunks.push([i, Math.min(j, lines.length - 1)]);
            i = j + 1;
        } else {
            i++;
        }
    }
    return chunks;
}

function rewriteChunk(lines) {
    let out = lines.slice();
    // Rounds: each pass rewrites the innermost candidates only (no candidate's header
    // inside another's body), bottom-up, then re-scans - so an outer loop whose body held
    // an inner one is rewritten against the text the inner rewrite left.
    for (let round = 0; round < 8; round++) {
        const { labelDefs, jumpers, loops } = findLoops(out.join("\n"));
        const rewrites = [];
        for (const loop of loops) {
            const rw = tryRewrite(out, loop, labelDefs, jumpers);
            if (rw) rewrites.push(rw);
        }
        const innermost = rewrites.filter((rw) => !rewrites.some((o) => o !== rw && o.header > rw.body[0] && o.header < rw.body[1]));
        if (innermost.length === 0) break;
        const applied = innermost.sort((a, b) => b.header - a.header);
        for (const rw of applied) {
        // Rebuild cleanly: init / cond / step.
        const initLine = out[rw.init];
        const indent = initLine.match(/^\s*/)[0];
        
        // Handle derived counter: the loop is `iw = -1; L:; iw = iw + 1; p = from + iw; ...; p <= to`
        // We want `for (p = from; p <= to; p++)` and drop the `iw` lines.
        if (rw.derived) {
            const { index, sum, from: sumFrom, counter } = rw.derived;
            // Find the init for `index`: `index = -1;`
            let indexInit = -1;
            for (let k = rw.header - 1; k >= 0; k--) {
                const m = out[k].match(new RegExp(`^\\s*${index}\\s*=\\s*(-?\\d+);\\s*$`));
                if (m) { indexInit = k; break; }
                if (/^\s*[A-Za-z_]\w*:\;/.test(out[k])) break; // a label above: stop
            }
            if (indexInit < 0) continue; // no init found, skip
            
            // The sum line is already known: `sum = sumFrom + index;`
            // The condition uses `counter` (the original), but we need it on `sum`.
            // Find the condition line (either inline or via a test temp).
            let condExpr = "";
            for (let j = rw.header + 1; j < rw.body[0]; j++) {
                // Inline: `if (!(counter op bound)) goto exit;`
                const cm = out[j].match(new RegExp(`^\\s*if\\s*\\(\\s*!\\(\\s*${counter}\\s*([<>]=?|!=)\\s*([^)]+)\\)\\s*\\)\\s*goto\\s+${rw.exit};\\s*$`));
                if (cm) {
                    condExpr = `${sum}${cm[1]}${cm[2].trim()}`;
                    break;
                }
                // Test temp: `_tmp = counter op bound;`
                const tm = out[j].match(new RegExp(`^\\s*_?[A-Za-z_]\\w*\\s*=\\s*${counter}\\s*([<>]=?|!=)\\s*([^;]+);\\s*$`));
                if (tm) {
                    condExpr = `${sum}${tm[1]}${tm[2].trim()}`;
                    break;
                }
            }
            if (!condExpr) continue; // no condition found
            
            // Build the for header: `for (sum = sumFrom; condExpr; sum++)`
            const forHeader = `${indent}for (${sum} = ${sumFrom}; ${condExpr}; ${sum}++) {`;
            
            // Body: from rw.body[0] to rw.latch, but skip the `iw = iw + 1` and `sum = ... + iw` lines.
            const body = [];
            for (let j = rw.body[0]; j < rw.body[1]; j++) {
                const line = out[j];
                // Skip the index increment and the sum assignment.
                if (new RegExp(`^\\s*${index}\\s*=\\s*${index}\\s*\\+\\s*1;\\s*$`).test(line)) continue;
                if (j === rw.derived.sumLine) continue;
                body.push(line.length > 0 ? " " + line : line);
            }
            
            const replacement = [forHeader, ...body, `${indent}}`];
            // Splice: from indexInit to rw.exit (inclusive).
            const from = indexInit;
            const to = rw.exit;
            out.splice(from, to - from + 1, ...replacement);
            continue;
        }
        
        // Normal counter walk (the for-walk's pre-incremented shape included: init k,
        // header `c = c + 1`, so the for starts at k + 1 and drops the header line).
        let initValue = initLine.match(new RegExp(`^\\s*${rw.counter}\\s*=\\s*([^;]+);`))[1].trim();
        if (rw.preInc >= 0) {
            initValue = /^-?\d+$/.test(initValue) ? String(Number(initValue) + 1) : `(${initValue}) + 1`;
        }
        const cond = rw.cond;
        const step = rw.sign === "-" ? `${rw.counter}--` : `${rw.counter}++`;
        const line = `${indent}for (${rw.counter} = ${initValue}; ${cond}; ${step}) {`;
        // Body lines get one more indent; the latch and back-jump are dropped.
        const body = [];
        for (let j = rw.body[0]; j < rw.body[1]; j++) {
            body.push(out[j].length > 0 ? " " + out[j] : out[j]);
        }
        const replacement = [
            ...rw.headerWork.map((h) => indent + h.text), // the header's bound reads, hoisted once
            line, ...body, `${indent}}`,
        ];
        // The for exits where the old jump went: fall through when the exit label is the
        // next line, else close with the goto (a walk nested in a loop exits to the
        // enclosing header, which the fall-through would skip).
        if (!rw.exitAdjacent) replacement.push(`${indent}goto ${rw.exitName};`);
        // Splice the loop's own lines: header label .. back-jump. Lines between the init
        // and the header (a bound temp, a spanOf) stay; the init line itself is dropped,
        // the for's init clause replacing it.
        out.splice(rw.header, rw.back - rw.header + 1, ...replacement);
        out.splice(rw.init, 1);
        }
    }
    return out;
}

function rewrite(text) {
    const lines = text.split("\n");
    const chunks = splitFunctions(lines);
    const out = lines.slice();
    // Rewrite bottom-up so earlier chunks' line numbers hold.
    for (const [a, b] of chunks.slice().reverse()) {
        const chunkLines = out.slice(a, b + 1);
        const rewritten = rewriteChunk(chunkLines);
        out.splice(a, b - a + 1, ...rewritten);
    }
    return out.join("\n");
}

// --- build and time ------------------------------------------------------------

function buildRow(cl, env, cpp, exe, extraFlags) {
    const flags = ["/nologo", "/std:c++20", "/EHsc", "/W3", "/bigobj", "/MD", "/O2", "/Ob3", "/DNDEBUG", "/GL",
        ...extraFlags, `/I${REPO}`, `/Fo${path.dirname(exe)}\\`, `/Fe${exe}`, cpp];
    const compiled = runProcess([cl, ...flags], { env });
    if (compiled.exit !== 0) {
        const errs = (compiled.stderr || compiled.stdout).split("\n").filter((l) => l.includes("error")).slice(0, 3).join(" | ");
        return { error: errs || "compile failed" };
    }
    return { exe, log: compiled.stderr + compiled.stdout };
}

function vecVerdicts(stderrText) {
    const lines = stderrText.split(/\r?\n/).filter((l) => /vec-report|loop (was not )?vectorized|remark/i.test(l));
    return lines.slice(0, 6).map((l) => l.trim()).join(" / ");
}

function median(times) {
    const sorted = [...times].sort((a, b) => a - b);
    return sorted[Math.floor(sorted.length / 2)];
}

async function main() {
    const opts = parseArgs(Bun.argv.slice(2));
    const env = developerEnv(hostArch(), TOOL);
    const cl = whichCl(env);
    if (!cl) fail("cl.exe not found on the Visual Studio PATH");
    const selected = ALL.filter((b) => opts.filters.length === 0 || opts.filters.some((f) => b.includes(f)));
    if (!opts.keep) rmSync(WORK, { recursive: true, force: true });
    mkdirSync(WORK, { recursive: true });

    const si = SIZES[opts.size];
    const rows = [];
    console.log(`proto-loops: goto vs for over the bench ports - cl ${path.basename(cl)}, size ${opts.size}, reps ${opts.reps}`);
    for (const name of selected) {
        const n = N[name][si];
        const work = path.join(WORK, name);
        mkdirSync(work, { recursive: true });
        const outCpp = transpile(name, n, work);
        const original = readFileSync(outCpp, "utf8");
        const rewritten = rewrite(original);
        const changed = rewritten !== original;
        const rwFile = path.join(work, "out-for.cpp");
        writeFileSync(rwFile, rewritten);

        const baseExe = path.join(work, "base.exe");
        const forExe = path.join(work, "for.exe");
        const base = buildRow(cl, env, outCpp, baseExe, []);
        const forRow = buildRow(cl, env, rwFile, forExe, ["/Qvec-report:2"]);
        if (base.error) { console.log(`== ${name}: base BUILD FAILED - ${base.error}`); continue; }
        if (forRow.error) { console.log(`== ${name}: for BUILD FAILED - ${forRow.error}`); continue; }

        const a = runProcess([baseExe], { env });
        const b = runProcess([forExe], { env });
        if (a.exit !== 0 || b.exit !== 0) { console.log(`== ${name}: RUN FAILED (base ${a.exit}, for ${b.exit})`); continue; }
        if (a.stdout !== b.stdout) { console.log(`== ${name}: OUTPUT DIFFERS - row dropped`); continue; }

        // Time interleaved, row order rotating.
        const times = { base: [], for: [] };
        const outs = { base: null, for: null };
        for (let rep = 0; rep < opts.reps; rep++) {
            for (const key of (rep % 2 === 0 ? ["base", "for"] : ["for", "base"])) {
                const exe = key === "base" ? baseExe : forExe;
                const run = runProcess([exe], { env });
                if (run.exit !== 0) { fail(`${name}: ${key} exited ${run.exit}`); }
                if (outs[key] === null) outs[key] = run.stdout;
                else if (run.stdout !== outs[key]) fail(`${name}: output drift on ${key}`);
                times[key].push(run.ms);
                Bun.sleepSync(200);
            }
        }
        const baseMs = median(times.base);
        const forMs = median(times.for);
        rows.push({ name, baseMs, forMs, changed });
        const delta = ((forMs - baseMs) / baseMs) * 100;
        // The vectorizer's verdict rides on the for row's own build (/Qvec-report:2).
        const vec = vecVerdicts(forRow.log || "");
        console.log(`== ${name} (n=${n})${changed ? "" : " [no loop rewritten]"}: ${baseMs.toFixed(0)} -> ${forMs.toFixed(0)} ms (${delta >= 0 ? "+" : ""}${delta.toFixed(1)}%)`);
        if (vec) console.log(`   vec: ${vec}`);
    }

    console.log("\nname         base ms   for ms   delta");
    let wins = 0;
    let losses = 0;
    for (const r of rows) {
        const delta = ((r.forMs - r.baseMs) / r.baseMs) * 100;
        if (delta <= -5) wins++;
        if (delta > 0.5) losses++;
        console.log(`${r.name.padEnd(12)}${r.baseMs.toFixed(0).padStart(7)}${r.forMs.toFixed(0).padStart(8)}${(delta >= 0 ? "+" : "") + delta.toFixed(1) + "%"}`);
    }
    console.log(`\ngate: ${wins} rows gained >=5%, ${losses} rows lost`);
    if (wins >= 3 && losses === 0) {
        console.log("GATE PASSED: proceed to step 1 (the recognition step, printing only)");
    } else {
        console.log("GATE NOT MET: stop with the table (plan step 0)");
    }
}

await main();