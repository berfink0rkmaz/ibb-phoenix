/*
 * Command palette: Ctrl+K (⌘K on a Mac) or a click on the top bar's search box opens it.
 * It finds classes and files of the open project, the studio's tabs, downloads and a few
 * commands. Everything runs in the page; the class list comes from the project tree endpoint.
 */
(function () {
    "use strict";

    const backdrop = document.getElementById("command-palette");
    const opener = document.getElementById("command-box");
    const input = document.getElementById("palette-input");
    const results = document.getElementById("palette-results");
    if (!backdrop || !opener || !input || !results) {
        return;
    }
    // The top bar is a frosted panel; a fixed element inside it would be placed relative to
    // the bar instead of the window, so the palette lives directly under <body>.
    document.body.appendChild(backdrop);

    const isMac = /Mac|iPhone|iPad/.test(navigator.platform || navigator.userAgent);
    const keyLabel = opener.querySelector(".command-key");
    if (isMac && keyLabel) {
        keyLabel.textContent = "⌘";
    }

    const MAX_RESULTS = 60;
    const workspace = document.getElementById("workspace");
    let files = null;
    let filesLoading = false;
    let shown = [];
    let active = 0;
    let lastFocus = null;

    opener.addEventListener("click", open);
    document.addEventListener("keydown", function (event) {
        if ((event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey && event.key.toLowerCase() === "k") {
            event.preventDefault();
            if (backdrop.hidden) {
                open();
            } else {
                close();
            }
        }
    });
    backdrop.addEventListener("mousedown", function (event) {
        if (event.target === backdrop) {
            close();
        }
    });
    input.addEventListener("input", function () {
        active = 0;
        render();
    });
    input.addEventListener("keydown", function (event) {
        // Handled here so that Esc does not also close a full screen view or a drawer behind.
        if (event.key === "Escape") {
            event.preventDefault();
            event.stopPropagation();
            close();
        } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
            event.preventDefault();
            event.stopPropagation();
            if (shown.length) {
                active = (active + (event.key === "ArrowDown" ? 1 : shown.length - 1)) % shown.length;
                highlight();
            }
        } else if (event.key === "Enter") {
            event.preventDefault();
            event.stopPropagation();
            if (shown[active]) {
                run(shown[active]);
            }
        }
    });

    function open() {
        lastFocus = document.activeElement;
        backdrop.hidden = false;
        input.value = "";
        active = 0;
        render();
        input.focus();
        if (workspace && files === null && !filesLoading) {
            loadFiles();
        }
    }

    function close() {
        backdrop.hidden = true;
        if (lastFocus && typeof lastFocus.focus === "function") {
            lastFocus.focus();
        }
    }

    // ---------- What can be found ----------

    function commands() {
        const list = [];
        if (workspace) {
            document.querySelectorAll(".studio-tab[data-tab]").forEach(function (button) {
                if (!button.disabled) {
                    list.push({ kind: "Sekme", label: button.textContent.trim(), detail: "sekmeye geç",
                        action: function () { button.click(); button.scrollIntoView({ block: "nearest" }); } });
                }
            });
            const report = document.querySelector('a[href$="/report.md"]');
            if (report) {
                list.push({ kind: "İndir", label: "Rapor (.md) indir", detail: "summary-report.md",
                    action: function () { report.click(); } });
            }
            const zip = document.querySelector('a[href$="/project.zip"]');
            if (zip) {
                list.push({ kind: "İndir", label: "Projeyi ZIP olarak indir", detail: "project.zip",
                    action: function () { zip.click(); } });
            }
        }
        document.querySelectorAll('#recent-card a[href*="/studio/"]').forEach(function (link) {
            const row = link.closest("li") || link;
            list.push({ kind: "Proje", label: (row.textContent || link.textContent).replace(/\s+/g, " ").trim(),
                detail: "stüdyoda aç", action: function () { window.location.href = link.href; } });
        });
        list.push({ kind: "Komut", label: "Yeni JAR yükle", detail: "ana sayfa",
            action: function () { window.location.href = "/"; } });
        list.push({ kind: "Komut", label: "Java Yükseltme stüdyosu", detail: "Java 11 / 17 / 21",
            action: function () {
                window.location.href = workspace
                    ? "/upgrade/" + encodeURIComponent(workspace.dataset.jobId) : "/upgrade";
            } });
        const theme = document.getElementById("theme-toggle");
        if (theme) {
            list.push({ kind: "Komut", label: "Koyu / açık temaya geç", detail: "tema",
                action: function () { theme.click(); } });
        }
        return list;
    }

    function loadFiles() {
        filesLoading = true;
        fetch("/web/jobs/" + encodeURIComponent(workspace.dataset.jobId) + "/tree?compact=false")
            .then(function (response) {
                if (!response.ok) {
                    throw new Error(String(response.status));
                }
                return response.json();
            })
            .then(function (tree) {
                files = [];
                collect(tree, files);
                if (!backdrop.hidden) {
                    render();
                }
            })
            .catch(function () {
                files = [];
            })
            .finally(function () {
                filesLoading = false;
            });
    }

    function collect(node, into) {
        if (node.children && node.children.length) {
            node.children.forEach(function (child) { collect(child, into); });
            return;
        }
        if (!node.path || node.directory) {
            return;
        }
        const javaFile = /^src\/main\/java\/.+\.java$/.test(node.path);
        const name = node.path.substring(node.path.lastIndexOf("/") + 1);
        into.push({
            kind: javaFile ? "Sınıf" : "Dosya",
            label: javaFile ? name.replace(/\.java$/, "") : name,
            detail: javaFile
                ? node.path.replace(/^src\/main\/java\//, "").replace(/\/[^/]+$/, "").replace(/\//g, ".")
                : node.path,
            errors: node.errors || 0,
            action: function () {
                const codeTab = document.getElementById("tab-button-code");
                if (codeTab) {
                    codeTab.click();
                }
                if (window.PhoenixEditor) {
                    window.PhoenixEditor.openFile(node.path);
                }
            }
        });
    }

    // ---------- Search and list ----------

    function lower(text) {
        return String(text).toLocaleLowerCase("tr");
    }

    function render() {
        const query = lower(input.value.trim());
        const words = query.split(/\s+/).filter(Boolean);
        let pool = commands();
        if (files) {
            // Without a query the list starts with the commands; classes come when typing.
            pool = words.length ? files.concat(pool) : pool.concat(files.slice(0, 20));
        }
        const scored = [];
        pool.forEach(function (entry, order) {
            const label = lower(entry.label);
            const haystack = label + " " + lower(entry.detail || "") + " " + lower(entry.kind);
            if (!words.every(function (word) { return haystack.indexOf(word) !== -1; })) {
                return;
            }
            let score = order / 10000;
            if (words.length) {
                score += label.indexOf(words[0]) === 0 ? 0 : label.indexOf(words[0]) !== -1 ? 1 : 2;
            }
            scored.push({ entry: entry, score: score });
        });
        scored.sort(function (a, b) { return a.score - b.score; });
        shown = scored.slice(0, MAX_RESULTS).map(function (item) { return item.entry; });
        if (active >= shown.length) {
            active = 0;
        }

        results.replaceChildren();
        if (shown.length === 0) {
            const empty = document.createElement("li");
            empty.className = "muted";
            empty.textContent = filesLoading ? "Sınıflar yükleniyor…" : "Sonuç yok.";
            results.appendChild(empty);
            return;
        }
        shown.forEach(function (entry, index) {
            const li = document.createElement("li");
            li.id = "palette-option-" + index;
            li.setAttribute("role", "option");
            li.appendChild(span("palette-kind", entry.kind));
            li.appendChild(span("palette-label mono", entry.label + (entry.errors ? "  ● " + entry.errors : "")));
            if (entry.detail) {
                li.appendChild(span("palette-detail mono", entry.detail));
            }
            li.addEventListener("mousemove", function () {
                if (active !== index) {
                    active = index;
                    highlight();
                }
            });
            li.addEventListener("click", function () { run(entry); });
            results.appendChild(li);
        });
        highlight();
    }

    function highlight() {
        Array.from(results.children).forEach(function (li, index) {
            const on = index === active;
            li.classList.toggle("active", on);
            li.setAttribute("aria-selected", String(on));
            if (on) {
                input.setAttribute("aria-activedescendant", li.id);
                li.scrollIntoView({ block: "nearest" });
            }
        });
    }

    function run(entry) {
        lastFocus = null;
        backdrop.hidden = true;
        entry.action();
    }

    function span(className, text) {
        const node = document.createElement("span");
        node.className = className;
        node.textContent = text;
        return node;
    }
})();
