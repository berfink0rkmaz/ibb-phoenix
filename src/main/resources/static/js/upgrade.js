/*
 * Module 2: the Java upgrade studio page. It starts an upgrade, follows it while it runs, lists
 * the changed files and shows each file's before/after difference.
 *
 * The upgrade engine (backend) is not written yet. This page already talks to the endpoints it
 * is planned to have, and while they do not answer it says so instead of failing silently:
 *   POST /web/upgrade/{id}?target=21&modules=true&jakarta=false  starts an upgrade
 *   GET  /web/upgrade/{id}                    {state, target, fromRelease, changes[{path, notes[]}],
 *                                              manualNotes[], build{status, errors, elapsedMillis}, log[], error}
 *   GET  /web/upgrade/{id}/diff?path=...      {path, before, after}
 *   GET  /web/upgrade/{id}/project.zip        the upgraded project
 * state is NONE, RUNNING, READY or FAILED. Server text is always put on the page as text.
 */
(function () {
    "use strict";

    const notice = document.getElementById("upgrade-notice");
    const form = document.getElementById("upgrade-form");
    if (!form) {
        return;
    }
    const base = "/web/upgrade/" + encodeURIComponent(form.dataset.jobId);
    const NOT_READY = "Yükseltme motoru (backend) henüz hazır değil. Bu sayfa hazır; motor eklenince "
        + "aynı düğme yükseltmeyi başlatacak.";

    const startButton = document.getElementById("upgrade-start");
    const formError = document.getElementById("upgrade-error");
    const result = document.getElementById("upgrade-result");
    const status = document.getElementById("upgrade-status");
    const zip = document.getElementById("upgrade-zip");
    const manual = document.getElementById("upgrade-manual");
    const fileList = document.getElementById("upgrade-files");
    const fileCount = document.getElementById("upgrade-file-count");
    const diffTitle = document.getElementById("upgrade-diff-title");
    const diffBody = document.getElementById("upgrade-diff");
    const log = document.getElementById("upgrade-log");

    let pollTimer = null;
    let selectedPath = null;
    let engineReady = true;

    // On load: is there an earlier upgrade of this project, and does the engine answer at all?
    getJson(base).then(show).catch(function (error) {
        if (error.status === 404 || error.status === 405) {
            engineMissing();
        }
        // Other errors are shown only when the user starts an upgrade.
    });

    form.addEventListener("submit", function (event) {
        event.preventDefault();
        if (!engineReady) {
            engineMissing();
            return;
        }
        const target = form.querySelector('input[name="target"]:checked');
        if (!target) {
            showError("Bir hedef Java sürümü seçin.");
            return;
        }
        showError(null);
        startButton.disabled = true;
        const params = new URLSearchParams({
            target: target.value,
            modules: String(document.getElementById("rule-modules").checked),
            jakarta: String(document.getElementById("rule-jakarta").checked)
        });
        fetch(base + "?" + params.toString(), { method: "POST" })
            .then(readJson)
            .then(function () {
                selectedPath = null;
                return getJson(base).then(show);
            })
            .catch(function (error) {
                startButton.disabled = false;
                if (error.status === 404 || error.status === 405) {
                    engineMissing();
                } else {
                    showError(error.message);
                }
            });
    });

    function engineMissing() {
        engineReady = false;
        notice.hidden = false;
        notice.textContent = NOT_READY;
        startButton.disabled = true;
        startButton.title = NOT_READY;
    }

    // ---------- Result ----------

    function show(data) {
        clearTimeout(pollTimer);
        if (!data || data.state === "NONE") {
            return;
        }
        result.hidden = false;
        startButton.disabled = data.state === "RUNNING";
        zip.hidden = data.state !== "READY";
        renderLog(data.log || []);

        if (data.state === "RUNNING") {
            setStatus("Java " + data.target + " için yükseltiliyor ve derleniyor…", "busy");
            pollTimer = setTimeout(function () { getJson(base).then(show).catch(onPollError); }, 1500);
        } else if (data.state === "FAILED") {
            setStatus(data.error || "Yükseltme tamamlanamadı.", "error");
        } else {
            const build = data.build || {};
            const from = data.fromRelease ? "Java " + data.fromRelease + " → " : "";
            const ok = build.status === "SUCCESS";
            setStatus(from + "Java " + data.target + " · " + (data.changes || []).length + " dosya değişti · Maven: "
                + (build.status || "?") + (build.errors ? " (" + build.errors + " derleme hatası)" : ""),
                ok ? "ok" : "warn");
        }

        manual.replaceChildren.apply(manual, (data.manualNotes || []).map(function (text) {
            return el("li", "", "⚠ " + text);
        }));
        renderFiles(data.changes || []);
    }

    function onPollError(error) {
        setStatus("Durum alınamadı: " + error.message, "error");
        startButton.disabled = false;
    }

    function renderFiles(changes) {
        fileCount.textContent = "(" + changes.length + ")";
        fileList.replaceChildren.apply(fileList, changes.map(function (change) {
            const li = document.createElement("li");
            const button = el("button", "upgrade-file" + (change.path === selectedPath ? " active" : ""), "");
            button.type = "button";
            button.appendChild(el("span", "mono", change.path));
            (change.notes || []).forEach(function (note) {
                button.appendChild(el("span", "sub", note));
            });
            button.addEventListener("click", function () { openDiff(change.path); });
            li.appendChild(button);
            return li;
        }));
        if (!selectedPath && changes.length) {
            openDiff(changes[0].path);
        }
    }

    function openDiff(path) {
        selectedPath = path;
        fileList.querySelectorAll(".upgrade-file").forEach(function (button) {
            button.classList.toggle("active", button.querySelector(".mono").textContent === path);
        });
        diffTitle.textContent = path;
        diffBody.replaceChildren(el("p", "muted small", "Fark yükleniyor…"));
        getJson(base + "/diff?path=" + encodeURIComponent(path)).then(function (data) {
            renderDiff(data.before || "", data.after || "");
        }).catch(function (error) {
            diffBody.replaceChildren(el("p", "form-error", "Fark alınamadı: " + error.message));
        });
    }

    // ---------- Before / after difference ----------

    /** A unified line diff: lines only in "before" are red (−), only in "after" green (+). */
    function renderDiff(before, after) {
        const a = before.replace(/\r\n?/g, "\n").split("\n");
        const b = after.replace(/\r\n?/g, "\n").split("\n");
        const rows = diffLines(a, b);
        const fragment = document.createDocumentFragment();
        let oldLine = 0;
        let newLine = 0;
        rows.forEach(function (row) {
            const line = el("div", "udiff-row udiff-" + row.kind, "");
            if (row.kind !== "add") {
                oldLine++;
            }
            if (row.kind !== "del") {
                newLine++;
            }
            line.appendChild(el("span", "udiff-num", row.kind === "add" ? "" : String(oldLine)));
            line.appendChild(el("span", "udiff-num", row.kind === "del" ? "" : String(newLine)));
            line.appendChild(el("span", "udiff-sign", row.kind === "add" ? "+" : row.kind === "del" ? "−" : " "));
            line.appendChild(el("span", "udiff-text", row.text || " "));
            fragment.appendChild(line);
        });
        diffBody.replaceChildren(fragment);
        const first = diffBody.querySelector(".udiff-add, .udiff-del");
        if (first) {
            diffBody.scrollTop = Math.max(0, first.offsetTop - 60);
        }
    }

    /** Longest common subsequence on lines, after trimming the common start and end. */
    function diffLines(a, b) {
        let start = 0;
        while (start < a.length && start < b.length && a[start] === b[start]) {
            start++;
        }
        let endA = a.length;
        let endB = b.length;
        while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) {
            endA--;
            endB--;
        }
        const rows = [];
        a.slice(0, start).forEach(function (text) { rows.push({ kind: "same", text: text }); });
        const midA = a.slice(start, endA);
        const midB = b.slice(start, endB);
        if (midA.length * midB.length > 4000000) {
            // Too large for an exact diff: show the changed middle as removed, then added.
            midA.forEach(function (text) { rows.push({ kind: "del", text: text }); });
            midB.forEach(function (text) { rows.push({ kind: "add", text: text }); });
        } else {
            const n = midA.length;
            const m = midB.length;
            const table = [];
            for (let i = 0; i <= n; i++) {
                table.push(new Uint32Array(m + 1));
            }
            for (let i = n - 1; i >= 0; i--) {
                for (let j = m - 1; j >= 0; j--) {
                    table[i][j] = midA[i] === midB[j] ? table[i + 1][j + 1] + 1 : Math.max(table[i + 1][j], table[i][j + 1]);
                }
            }
            let i = 0;
            let j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && midA[i] === midB[j]) {
                    rows.push({ kind: "same", text: midA[i] });
                    i++;
                    j++;
                } else if (j < m && (i === n || table[i][j + 1] >= table[i + 1][j])) {
                    rows.push({ kind: "add", text: midB[j] });
                    j++;
                } else {
                    rows.push({ kind: "del", text: midA[i] });
                    i++;
                }
            }
        }
        a.slice(endA).forEach(function (text) { rows.push({ kind: "same", text: text }); });
        return rows;
    }

    // ---------- Helpers ----------

    function renderLog(lines) {
        log.replaceChildren.apply(log, lines.map(function (text) {
            const kind = text.indexOf("[ERROR]") !== -1 ? " error" : text.indexOf("[WARNING]") !== -1 ? " warning" : "";
            return el("div", "terminal-line" + kind, text || " ");
        }));
    }

    function setStatus(text, kind) {
        status.textContent = text;
        status.className = "small status-" + (kind || "ok");
    }

    function showError(text) {
        formError.hidden = !text;
        formError.textContent = text || "";
    }

    function getJson(url) {
        return fetch(url, { cache: "no-store" }).then(readJson);
    }

    function readJson(response) {
        return response.json().catch(function () { return {}; }).then(function (data) {
            if (!response.ok) {
                const error = new Error(data.error || data.message || ("İstek başarısız (" + response.status + ")"));
                error.status = response.status;
                throw error;
            }
            return data;
        });
    }

    function el(tag, className, text) {
        const node = document.createElement(tag);
        if (className) {
            node.className = className;
        }
        if (text) {
            node.textContent = text;
        }
        return node;
    }
})();
