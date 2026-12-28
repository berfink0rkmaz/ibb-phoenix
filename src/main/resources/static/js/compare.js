/*
 * Tab 2 of the studio: the job's decompiler (left) next to the other engine (right) for one
 * class at a time. Lines are paired with a line diff so both sides stay level, the two panes
 * scroll together, and one button puts the other engine's code into the project and runs Maven.
 * Code is put on the page only as text or as highlight.js's escaped output.
 */
(function () {
    "use strict";

    const workspace = document.getElementById("workspace");
    const panel = document.getElementById("tab-compare");
    if (!workspace || !panel) {
        return;
    }
    const base = "/web/jobs/" + encodeURIComponent(workspace.dataset.jobId);

    const tabButtons = Array.from(workspace.querySelectorAll(".studio-tab[data-tab]"));
    const search = document.getElementById("compare-search");
    const results = document.getElementById("compare-results");
    const reasons = document.getElementById("compare-reasons");
    const status = document.getElementById("compare-status");
    const swapButton = document.getElementById("compare-swap");
    const left = document.getElementById("compare-left");
    const right = document.getElementById("compare-right");
    const leftTitle = document.getElementById("compare-left-title");
    const rightTitle = document.getElementById("compare-right-title");

    /** Above this many line pairs the exact diff is skipped and the middle is shown as one change. */
    const MAX_DIFF_CELLS = 4000000;

    let overview = null;
    let current = null;
    let loading = false;
    let pollTimer = null;
    /** The outcome of the last swap, kept on screen while that class stays selected. */
    let swapNote = null;
    /** A class asked for from another tab before the class list had loaded. */
    let pendingPath = null;

    // ---------- Tabs of the studio ----------

    function showTab(name) {
        if (name !== "compare" && panel.classList.contains("fullscreen")) {
            setFullscreen(false);
        }
        tabButtons.forEach(function (button) {
            const selected = button.dataset.tab === name;
            button.classList.toggle("active", selected);
            button.setAttribute("aria-selected", String(selected));
            document.getElementById(button.getAttribute("aria-controls")).hidden = !selected;
        });
        if (name === "compare" && !overview && !loading) {
            loadOverview();
        }
    }

    tabButtons.forEach(function (button) {
        button.addEventListener("click", function () {
            showTab(button.dataset.tab);
        });
    });

    /** Lets the other tabs open one class here, such as "Vineflower Diff ile Karşılaştır" in tab 5. */
    window.PhoenixCompare = {
        showClass: function (path) {
            if (overview && entryOf(path)) {
                showTab("compare");
                swapNote = null;
                selectClass(path);
                return;
            }
            pendingPath = path;
            showTab("compare");
        },
        showTab: showTab
    };

    // ---------- Class list ----------

    function loadOverview(selectPath) {
        loading = true;
        return getJson(base + "/compare")
            .then(function (data) {
                overview = data;
                leftTitle.textContent = data.primaryEngine;
                rightTitle.textContent = data.alternativeEngine;
                if (data.state === "RUNNING") {
                    overview = null;
                    setStatus(data.alternativeEngine + " bu JAR'ı çeviriyor… (ilk açılışta bir kez yapılır)");
                    clearTimeout(pollTimer);
                    pollTimer = setTimeout(function () { loadOverview(selectPath); }, 1500);
                    return;
                }
                if (data.state === "FAILED") {
                    setStatus(data.error, "error");
                    return;
                }
                fillPicker(data, selectPath);
            })
            .catch(function (error) {
                overview = null;
                setStatus(error.message, "error");
            })
            .finally(function () {
                loading = false;
            });
    }

    function fillPicker(data, selectPath) {
        selectPath = selectPath || pendingPath;
        pendingPath = null;
        const review = data.classes.filter(function (entry) { return entry.review; });
        search.disabled = data.classes.length === 0;
        search.placeholder = "Sınıf adı ara…";
        if (!data.classes.length) {
            setStatus("Projede karşılaştırılacak .java dosyası yok.");
            return;
        }
        const wanted = selectPath && data.classes.some(function (entry) { return entry.path === selectPath; })
            ? selectPath : data.classes[0].path;
        if (!swapNote) setStatus(review.length
            ? review.length + " sınıf incelenmeli. Arama listesinin başında ⚠ ile gösteriliyorlar."
            : "İki motor da bütün sınıfları sorunsuz çevirdi; farklar yalnızca yazım biçiminde olabilir.");
        selectClass(wanted);
    }

    /** "src/main/java/a/b/Foo.java" → "Foo": the list shows class names without the package. */
    function simpleName(path) {
        return path.replace(/^.*\//, "").replace(/\.java$/, "");
    }

    /** "src/main/java/a/b/Foo.java" → "a.b.Foo", shown only as a tooltip. */
    function fullName(path) {
        return path.replace(/^src\/main\/java\//, "").replace(/\.java$/, "").replace(/\//g, ".");
    }

    function selectClass(path) {
        search.value = simpleName(path);
        closeResults();
        loadClass(path);
    }

    // ---------- Class search ----------

    let matches = [];
    let active = -1;

    /** Classes whose simple name contains the typed text; classes to review come first. */
    function findMatches(text) {
        const query = text.trim().toLocaleLowerCase("tr");
        const found = overview.classes.filter(function (entry) {
            return simpleName(entry.path).toLocaleLowerCase("tr").includes(query);
        });
        return found.filter(function (entry) { return entry.review; })
            .concat(found.filter(function (entry) { return !entry.review; }));
    }

    function openResults() {
        if (!overview || search.disabled) {
            return;
        }
        matches = findMatches(current && search.value === simpleName(current.path) ? "" : search.value);
        active = -1;
        const items = matches.map(function (entry, index) {
            const item = document.createElement("li");
            item.setAttribute("role", "option");
            item.title = fullName(entry.path);
            item.classList.toggle("review", entry.review);
            item.textContent = (entry.review ? "⚠ " : "") + simpleName(entry.path)
                + (entry.currentEngine !== overview.primaryEngine ? "  [" + entry.currentEngine + "]" : "");
            item.addEventListener("mousedown", function (event) {
                event.preventDefault();
                swapNote = null;
                selectClass(matches[index].path);
            });
            return item;
        });
        if (!items.length) {
            const empty = document.createElement("li");
            empty.className = "empty";
            empty.textContent = "Bu adla sınıf yok.";
            items.push(empty);
        }
        results.replaceChildren.apply(results, items);
        results.hidden = false;
        search.setAttribute("aria-expanded", "true");
    }

    function closeResults() {
        results.hidden = true;
        search.setAttribute("aria-expanded", "false");
        active = -1;
    }

    function highlight(index) {
        const items = results.querySelectorAll("li[role=option]");
        if (!items.length) {
            return;
        }
        active = (index + items.length) % items.length;
        items.forEach(function (item, i) { item.setAttribute("aria-selected", String(i === active)); });
        items[active].scrollIntoView({ block: "nearest" });
    }

    search.addEventListener("focus", openResults);
    search.addEventListener("input", openResults);
    search.addEventListener("blur", function () {
        closeResults();
        if (current) {
            search.value = simpleName(current.path);
        }
    });
    search.addEventListener("keydown", function (event) {
        if (event.key === "ArrowDown" || event.key === "ArrowUp") {
            event.preventDefault();
            if (results.hidden) openResults();
            highlight(active + (event.key === "ArrowDown" ? 1 : -1));
        } else if (event.key === "Enter") {
            event.preventDefault();
            const pick = matches[active >= 0 ? active : 0];
            if (pick) {
                swapNote = null;
                selectClass(pick.path);
                search.blur();
            }
        } else if (event.key === "Escape" && !results.hidden) {
            event.stopPropagation();
            search.blur();
        }
    });

    function entryOf(path) {
        return overview && overview.classes.find(function (entry) { return entry.path === path; });
    }

    // ---------- One class ----------

    function loadClass(path) {
        const entry = entryOf(path);
        reasons.textContent = entry && entry.reasons.length ? "⚠ İnceleme önerilir: " + entry.reasons.join(" · ") : "";
        swapButton.disabled = true;
        left.replaceChildren(note("Yükleniyor…"));
        right.replaceChildren(note("Yükleniyor…"));
        return getJson(base + "/compare/class?path=" + encodeURIComponent(path))
            .then(function (diff) {
                current = diff;
                render(diff);
                updateSwapButton();
            })
            .catch(function (error) {
                left.replaceChildren(note(error.message));
                right.replaceChildren();
            });
    }

    function updateSwapButton() {
        if (!current) {
            return;
        }
        const usingAlternative = current.currentEngine === current.alternativeEngine;
        const target = usingAlternative ? current.primaryEngine : current.alternativeEngine;
        const available = usingAlternative ? current.primarySource !== null : current.alternativeSource !== null;
        swapButton.dataset.engine = target;
        swapButton.textContent = usingAlternative
            ? "Bu Sınıfı " + target + " Çıktısına Geri Al & Yeniden Derle"
            : "Bu Sınıfı " + target + " Çıktısıyla Değiştir & Yeniden Derle";
        swapButton.disabled = !available;
        leftTitle.textContent = current.primaryEngine + (usingAlternative ? "" : " · projede");
        rightTitle.textContent = current.alternativeEngine + (usingAlternative ? " · projede" : "");
    }

    swapButton.addEventListener("click", function () {
        if (!current) {
            return;
        }
        const path = current.path;
        const engine = swapButton.dataset.engine;
        swapButton.disabled = true;
        search.disabled = true;
        setStatus("Sınıf " + engine + " çıktısıyla değiştiriliyor ve Maven yeniden derliyor…", "busy");
        fetch(base + "/compare/swap?path=" + encodeURIComponent(path) + "&engine=" + encodeURIComponent(engine),
            { method: "POST" })
            .then(readJson)
            .then(function (result) {
                updateScorecard(result);
                const message = "Derleme bitti: Maven " + result.buildStatus + ", "
                    + result.result.compiledClasses + "/" + result.result.totalClasses + " sınıf derlendi (%"
                    + result.result.successRate + ")."
                    + (result.errorsInFile ? " Bu dosyada " + result.errorsInFile + " derleme hatası var." : " Bu dosyada derleme hatası yok.");
                swapNote = { path: path, text: message, kind: result.buildStatus === "SUCCESS" ? "ok" : "warn" };
                setStatus(swapNote.text, swapNote.kind);
                if (window.PhoenixEditor) {
                    window.PhoenixEditor.refresh(path);
                }
                return loadOverview(path);
            })
            .catch(function (error) {
                setStatus(error.message, "error");
                updateSwapButton();
            })
            .finally(function () {
                search.disabled = false;
            });
    });

    /** The compile card and the summary line at the top of the page show the new numbers. */
    function updateScorecard(result) {
        const rate = result.result.successRate;
        const ring = document.querySelector("#card-compile .ring");
        if (ring) {
            ring.style.setProperty("--rate", String(rate));
            ring.classList.remove("ring-ok", "ring-warn", "ring-error");
            ring.classList.add(rate >= 90 ? "ring-ok" : rate >= 50 ? "ring-warn" : "ring-error");
            ring.setAttribute("aria-label", "%" + rate + ", " + result.result.compiledClasses + "/"
                + result.result.totalClasses + " sınıf derlendi");
            ring.querySelector(".ring-value").textContent = "%" + rate;
        }
        setText('[data-testid="compiled"]', String(result.result.compiledClasses));
        setText('[data-testid="total"]', String(result.result.totalClasses));
        setText("#card-compile-detail", "Maven: " + result.scorecard.buildStatus + " · "
            + result.scorecard.manualActions + " madde elle incelenmeli");
        setText(".studio-summary", result.scorecard.compilationSummary);
    }

    function setText(selector, text) {
        const element = document.querySelector(selector);
        if (element) {
            element.textContent = text;
        }
    }

    // ---------- Line diff ----------

    /**
     * Pairs the lines of both sides: "same" rows, "mod" rows (changed on both sides),
     * "del" rows (left only) and "add" rows (right only). Leading and trailing equal lines are
     * matched first; the middle uses a longest-common-subsequence table.
     */
    function diffLines(a, b) {
        let start = 0;
        while (start < a.length && start < b.length && same(a[start], b[start])) {
            start++;
        }
        let endA = a.length;
        let endB = b.length;
        while (endA > start && endB > start && same(a[endA - 1], b[endB - 1])) {
            endA--;
            endB--;
        }
        const rows = [];
        for (let i = 0; i < start; i++) {
            rows.push({ type: "same", left: i, right: i });
        }
        const midA = endA - start;
        const midB = endB - start;
        let ops;
        if (midA * midB > MAX_DIFF_CELLS) {
            ops = [];
            for (let i = 0; i < midA; i++) ops.push({ type: "del", left: start + i });
            for (let j = 0; j < midB; j++) ops.push({ type: "add", right: start + j });
        } else {
            ops = lcsOps(a, b, start, endA, endB);
        }
        pairChanges(ops).forEach(function (row) { rows.push(row); });
        for (let i = 0; i < a.length - endA; i++) {
            rows.push({ type: "same", left: endA + i, right: endB + i });
        }
        return rows;
    }

    function same(x, y) {
        return x.trim() === y.trim();
    }

    function lcsOps(a, b, start, endA, endB) {
        const n = endA - start;
        const m = endB - start;
        const width = m + 1;
        const table = new Uint32Array((n + 1) * (m + 1));
        for (let i = n - 1; i >= 0; i--) {
            for (let j = m - 1; j >= 0; j--) {
                table[i * width + j] = same(a[start + i], b[start + j])
                    ? table[(i + 1) * width + j + 1] + 1
                    : Math.max(table[(i + 1) * width + j], table[i * width + j + 1]);
            }
        }
        const ops = [];
        let i = 0;
        let j = 0;
        while (i < n && j < m) {
            if (same(a[start + i], b[start + j])) {
                ops.push({ type: "same", left: start + i, right: start + j });
                i++;
                j++;
            } else if (table[(i + 1) * width + j] >= table[i * width + j + 1]) {
                ops.push({ type: "del", left: start + i });
                i++;
            } else {
                ops.push({ type: "add", right: start + j });
                j++;
            }
        }
        for (; i < n; i++) ops.push({ type: "del", left: start + i });
        for (; j < m; j++) ops.push({ type: "add", right: start + j });
        return ops;
    }

    /** Puts a run of removed lines next to the run of added lines that follows it. */
    function pairChanges(ops) {
        const rows = [];
        let k = 0;
        while (k < ops.length) {
            if (ops[k].type === "same") {
                rows.push(ops[k]);
                k++;
                continue;
            }
            const dels = [];
            const adds = [];
            while (k < ops.length && ops[k].type !== "same") {
                (ops[k].type === "del" ? dels : adds).push(ops[k]);
                k++;
            }
            const count = Math.max(dels.length, adds.length);
            for (let r = 0; r < count; r++) {
                const del = dels[r];
                const add = adds[r];
                rows.push({
                    type: del && add ? "mod" : del ? "del" : "add",
                    left: del ? del.left : undefined,
                    right: add ? add.right : undefined
                });
            }
        }
        return rows;
    }

    // ---------- Rendering ----------

    function render(diff) {
        if (diff.primarySource === null || diff.alternativeSource === null) {
            const missing = diff.primarySource === null ? diff.primaryEngine : diff.alternativeEngine;
            setStatus(missing + " bu sınıf için dosya üretmedi.", "warn");
        }
        const a = lines(diff.primarySource);
        const b = lines(diff.alternativeSource);
        const rows = diffLines(a, b);
        const leftHtml = colour(diff.primarySource, diff.path);
        const rightHtml = colour(diff.alternativeSource, diff.path);
        const leftFragment = document.createDocumentFragment();
        const rightFragment = document.createDocumentFragment();
        let changes = 0;
        rows.forEach(function (row) {
            if (row.type !== "same") {
                changes++;
            }
            leftFragment.appendChild(rowElement(row.type, row.left, a, leftHtml));
            rightFragment.appendChild(rowElement(row.type, row.right, b, rightHtml));
        });
        left.replaceChildren(wrap(leftFragment));
        right.replaceChildren(wrap(rightFragment));
        left.scrollTop = 0;
        right.scrollTop = 0;
        if (diff.primarySource !== null && diff.alternativeSource !== null) {
            const text = changes ? changes + " satırda fark var." : "İki motorun çıktısı satır satır aynı.";
            if (swapNote && swapNote.path === diff.path) {
                setStatus(swapNote.text + " " + text, swapNote.kind);
            } else {
                setStatus(text);
            }
        }
    }

    function lines(text) {
        return text === null ? [] : text.replace(/\r\n?/g, "\n").split("\n");
    }

    function colour(text, path) {
        if (text === null || !window.PhoenixEditor) {
            return null;
        }
        return window.PhoenixEditor.highlightedLines(text.replace(/\r\n?/g, "\n"), window.PhoenixEditor.languageOf(path));
    }

    function rowElement(type, index, source, html) {
        const row = document.createElement("div");
        const filler = index === undefined;
        row.className = "code-line diff-row diff-" + (filler ? "empty" : type);
        const number = document.createElement("span");
        number.className = "code-ln";
        number.textContent = filler ? "" : String(index + 1);
        const content = document.createElement("span");
        content.className = "code-text";
        if (!filler) {
            if (html) {
                // highlight.js escapes the source; only its own <span class="hljs-…"> tags remain.
                content.innerHTML = html[index] || "";
            } else {
                content.textContent = source[index];
            }
        }
        row.append(number, content);
        return row;
    }

    function wrap(fragment) {
        const box = document.createElement("div");
        box.className = "code-lines hljs";
        box.appendChild(fragment);
        return box;
    }

    // ---------- Synchronised scrolling ----------

    let syncing = null;
    function syncScroll(from, to) {
        from.addEventListener("scroll", function () {
            if (syncing === to) {
                syncing = null;
                return;
            }
            syncing = from;
            to.scrollTop = from.scrollTop;
            to.scrollLeft = from.scrollLeft;
        });
    }
    syncScroll(left, right);
    syncScroll(right, left);

    // ---------- Full screen ----------

    const fullscreenButton = document.getElementById("compare-fullscreen");
    const FULLSCREEN_TITLE = fullscreenButton.title;

    /** Same as the code editor: only this tab fills the window, with a visible way out. */
    function setFullscreen(on) {
        panel.classList.toggle("fullscreen", on);
        document.body.classList.toggle("editor-fullscreen-open", on);
        fullscreenButton.setAttribute("aria-pressed", String(on));
        fullscreenButton.textContent = on ? "✕ Tam ekrandan çık" : "⛶";
        fullscreenButton.title = on ? "Karşılaştırmayı küçült" : FULLSCREEN_TITLE;
    }

    fullscreenButton.addEventListener("click", function () {
        setFullscreen(!panel.classList.contains("fullscreen"));
    });

    document.addEventListener("keydown", function (event) {
        if (event.key === "Escape" && panel.classList.contains("fullscreen")) {
            setFullscreen(false);
        }
    });

    // ---------- Helpers ----------

    function setStatus(text, kind) {
        status.textContent = text;
        status.className = "compare-status small" + (kind ? " status-" + kind : " muted");
    }

    function note(text) {
        const p = document.createElement("p");
        p.className = "editor-empty muted small";
        p.textContent = text;
        return p;
    }

    function getJson(url) {
        return fetch(url).then(readJson);
    }

    function readJson(response) {
        return response.json().catch(function () { return {}; }).then(function (data) {
            if (!response.ok) {
                throw new Error(data.error || data.message || ("İstek başarısız (" + response.status + ")"));
            }
            return data;
        });
    }
})();
