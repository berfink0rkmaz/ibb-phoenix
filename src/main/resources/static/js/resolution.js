/*
 * Tab 5 of the studio: the report's "to review by hand" list and the Maven terminal.
 * Ticks ("✓ İncelendi") are kept in this browser's localStorage per job, so they survive a
 * page reload but are not shared. Server text is always set as text, never as HTML.
 */
(function () {
    "use strict";

    const workspace = document.getElementById("workspace");
    const panel = document.getElementById("tab-resolve");
    const tabButton = document.getElementById("tab-button-resolve");
    if (!workspace || !panel || !tabButton) {
        return;
    }
    const jobId = workspace.dataset.jobId;
    const base = "/web/jobs/" + encodeURIComponent(jobId);
    const storageKey = "phoenix-reviewed-" + jobId;
    /** Above this many lines the terminal shows the end only, to keep the page fast. */
    const MAX_RENDERED_LINES = 20000;

    const CATEGORY_LABEL = {
        COMPILE: "Derleme",
        DECOMPILE: "Decompile",
        UNREADABLE: "Bozuk sınıf",
        DEPENDENCY: "Bağımlılık",
        PROJECT: "Proje"
    };

    const list = document.getElementById("resolve-list");
    const status = document.getElementById("resolve-status");
    const hideDone = document.getElementById("resolve-hide-done");
    const pills = Array.from(panel.querySelectorAll("#resolve-pills .pill"));
    const terminal = document.getElementById("terminal");
    const terminalStatus = document.getElementById("terminal-status");
    const errorsOnly = document.getElementById("terminal-errors");
    const terminalSearch = document.getElementById("terminal-search");
    const copyButton = document.getElementById("terminal-copy");

    let items = null;
    let log = null;
    let lines = [];
    let filter = "ALL";
    let reviewed = readReviewed();
    let loading = false;

    tabButton.addEventListener("click", function () {
        // A swap in tab 2 rebuilds the project, so both are fetched again on every visit.
        if (!loading) {
            load();
        }
    });

    pills.forEach(function (pill) {
        pill.addEventListener("click", function () {
            filter = pill.dataset.filter;
            pills.forEach(function (other) {
                const on = other === pill;
                other.classList.toggle("active", on);
                other.setAttribute("aria-pressed", String(on));
            });
            renderList();
        });
    });
    hideDone.addEventListener("change", renderList);
    errorsOnly.addEventListener("change", renderTerminal);
    terminalSearch.addEventListener("input", renderTerminal);
    copyButton.addEventListener("click", function () {
        if (log === null) {
            return;
        }
        copyText(log).then(function () {
            copyButton.textContent = "✓ Kopyalandı";
            setTimeout(function () { copyButton.textContent = "Logu kopyala"; }, 1600);
        }, function () {
            terminalStatus.textContent = "Panoya kopyalanamadı. Tarayıcı izin vermedi.";
        });
    });

    function load() {
        loading = true;
        const listRequest = fetch(base + "/resolution").then(readJson).then(function (data) {
            items = data;
            Object.keys(CATEGORY_LABEL).forEach(function (key) {
                panel.querySelector('[data-count="' + key + '"]').textContent = String(data.counts[key] || 0);
            });
            panel.querySelector('[data-count="ALL"]').textContent = String(data.items.length);
            renderList();
        }).catch(function (error) {
            status.textContent = "İnceleme listesi alınamadı: " + error.message;
        });
        const logRequest = fetch(base + "/maven-log").then(function (response) {
            if (!response.ok) {
                throw new Error("İstek başarısız (" + response.status + ")");
            }
            return response.text();
        }).then(function (text) {
            log = text;
            lines = text.replace(/\r\n?/g, "\n").split("\n");
            if (lines.length && lines[lines.length - 1] === "") {
                lines.pop();
            }
            renderTerminal();
        }).catch(function (error) {
            terminalStatus.textContent = "Maven çıktısı alınamadı: " + error.message;
        });
        Promise.all([listRequest, logRequest]).finally(function () {
            loading = false;
        });
    }

    function readJson(response) {
        return response.json().catch(function () { return {}; }).then(function (data) {
            if (!response.ok) {
                throw new Error(data.error || data.message || ("İstek başarısız (" + response.status + ")"));
            }
            return data;
        });
    }

    // ---------- Review list ----------

    function renderList() {
        if (!items) {
            return;
        }
        const visible = items.items.filter(function (item) {
            return (filter === "ALL" || item.category === filter) && !(hideDone.checked && reviewed[item.key]);
        });
        list.replaceChildren.apply(list, visible.map(renderItem));
        const done = items.items.filter(function (item) { return reviewed[item.key]; }).length;
        if (items.items.length === 0) {
            status.textContent = "Elle incelenecek madde yok. 🎉";
        } else {
            status.textContent = done + " / " + items.items.length + " madde incelendi"
                + (visible.length !== items.items.length ? " · " + visible.length + " madde gösteriliyor" : "") + ".";
        }
    }

    function renderItem(item) {
        const li = el("li", "resolve-item" + (reviewed[item.key] ? " done" : ""), "");

        const box = document.createElement("input");
        box.type = "checkbox";
        box.checked = Boolean(reviewed[item.key]);
        box.title = "✓ İncelendi";
        box.setAttribute("aria-label", "İncelendi: " + item.item);
        box.addEventListener("change", function () {
            if (box.checked) {
                reviewed[item.key] = true;
            } else {
                delete reviewed[item.key];
            }
            writeReviewed();
            renderList();
        });
        li.appendChild(box);

        const main = el("div", "resolve-main", "");
        const head = el("div", "resolve-head", "");
        head.appendChild(el("span", "tag tag-" + item.category, CATEGORY_LABEL[item.category] || item.category));
        head.appendChild(el("span", "resolve-name mono", item.item));
        main.appendChild(head);
        main.appendChild(el("p", "resolve-reason", item.reason));

        const actions = el("div", "resolve-actions", "");
        if (item.sourceFile && window.PhoenixEditor) {
            const go = el("button", "icon-button small",
                item.line ? "Stüdyoda Satıra Git →" : "Stüdyoda Aç →");
            go.type = "button";
            go.title = item.sourceFile + (item.line ? ":" + item.line : "");
            go.addEventListener("click", function () {
                document.getElementById("tab-button-code").click();
                window.PhoenixEditor.openFile(item.sourceFile, item.line || undefined);
            });
            actions.appendChild(go);
        }
        if (item.diffable && window.PhoenixCompare) {
            const diff = el("button", "icon-button small", "Vineflower Diff ile Karşılaştır →");
            diff.type = "button";
            diff.title = "Bu sınıfı CFR ↔ Vineflower sekmesinde aç";
            diff.addEventListener("click", function () {
                window.PhoenixCompare.showClass(item.sourceFile);
            });
            actions.appendChild(diff);
        }
        if (item.category === "DEPENDENCY") {
            const deps = el("button", "icon-button small", "Bağımlılıklarda göster →");
            deps.type = "button";
            deps.addEventListener("click", function () {
                document.getElementById("tab-button-deps").click();
            });
            actions.appendChild(deps);
        }
        if (actions.childNodes.length) {
            main.appendChild(actions);
        }
        li.appendChild(main);
        return li;
    }

    function readReviewed() {
        try {
            return JSON.parse(localStorage.getItem(storageKey) || "{}") || {};
        } catch (ignored) {
            return {};
        }
    }

    function writeReviewed() {
        try {
            localStorage.setItem(storageKey, JSON.stringify(reviewed));
        } catch (ignored) {
            // Private mode: the ticks then last until the page is closed.
        }
    }

    // ---------- Maven terminal ----------

    function kindOf(line) {
        if (line.indexOf("[ERROR]") !== -1) {
            return "error";
        }
        if (line.indexOf("[WARNING]") !== -1) {
            return "warning";
        }
        return line.indexOf("[INFO]") !== -1 ? "info" : "";
    }

    function renderTerminal() {
        if (log === null) {
            return;
        }
        const query = terminalSearch.value.trim().toLowerCase();
        let shown = lines.filter(function (line) {
            if (errorsOnly.checked && line.indexOf("[ERROR]") === -1) {
                return false;
            }
            return !query || line.toLowerCase().indexOf(query) !== -1;
        });
        const total = shown.length;
        if (shown.length > MAX_RENDERED_LINES) {
            shown = shown.slice(shown.length - MAX_RENDERED_LINES);
        }
        const fragment = document.createDocumentFragment();
        shown.forEach(function (line) {
            const row = el("div", "terminal-line " + kindOf(line), "");
            appendWithMarks(row, line, query);
            fragment.appendChild(row);
        });
        terminal.replaceChildren(fragment);
        terminal.scrollTop = errorsOnly.checked || query ? 0 : terminal.scrollHeight;

        const errorCount = lines.filter(function (line) { return line.indexOf("[ERROR]") !== -1; }).length;
        terminalStatus.textContent = lines.length === 0
            ? "Maven çıktısı boş."
            : total + " / " + lines.length + " satır gösteriliyor · " + errorCount + " [ERROR] satırı"
                + (total > MAX_RENDERED_LINES ? " · yalnızca son " + MAX_RENDERED_LINES + " satır çizildi" : "") + ".";
    }

    /** Adds the line as text; matches of the search are wrapped in <mark>. */
    function appendWithMarks(row, line, query) {
        if (!query) {
            row.textContent = line || " ";
            return;
        }
        const lower = line.toLowerCase();
        let from = 0;
        let at = lower.indexOf(query);
        while (at !== -1) {
            row.appendChild(document.createTextNode(line.substring(from, at)));
            row.appendChild(el("mark", "", line.substring(at, at + query.length)));
            from = at + query.length;
            at = lower.indexOf(query, from);
        }
        row.appendChild(document.createTextNode(line.substring(from)));
    }

    // ---------- Helpers ----------

    /** The Clipboard API needs https or localhost; on plain http over the network a hidden text box is used. */
    function copyText(text) {
        if (navigator.clipboard && window.isSecureContext) {
            return navigator.clipboard.writeText(text);
        }
        return new Promise(function (resolve, reject) {
            const box = document.createElement("textarea");
            box.value = text;
            box.setAttribute("readonly", "");
            box.style.position = "fixed";
            box.style.opacity = "0";
            document.body.appendChild(box);
            box.select();
            let ok = false;
            try {
                ok = document.execCommand("copy");
            } catch (ignored) {
                ok = false;
            }
            box.remove();
            if (ok) {
                resolve();
            } else {
                reject(new Error("copy"));
            }
        });
    }

    // ---------- Full screen for the terminal ----------

    const terminalPanel = terminal.closest(".terminal-panel");
    const fullscreenButton = document.getElementById("terminal-fullscreen");
    const FULLSCREEN_TITLE = fullscreenButton.title;

    /** Same as the editor and the comparison: only the terminal fills the window. */
    function setFullscreen(on) {
        terminalPanel.classList.toggle("fullscreen", on);
        document.body.classList.toggle("editor-fullscreen-open", on);
        fullscreenButton.setAttribute("aria-pressed", String(on));
        fullscreenButton.textContent = on ? "✕ Tam ekrandan çık" : "⛶";
        fullscreenButton.title = on ? "Terminali küçült" : FULLSCREEN_TITLE;
    }

    fullscreenButton.addEventListener("click", function () {
        setFullscreen(!terminalPanel.classList.contains("fullscreen"));
    });

    document.addEventListener("keydown", function (event) {
        if (event.key === "Escape" && terminalPanel.classList.contains("fullscreen")) {
            setFullscreen(false);
        }
    });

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
