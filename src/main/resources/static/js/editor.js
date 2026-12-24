/*
 * Tab 1 of the studio: the Octotree-style project tree on the left and the multi-tab code
 * reader in the middle. Files come from /web/jobs/{id}/tree and /web/jobs/{id}/file and are
 * coloured with the local copy of highlight.js. Every name and every line of code is put on
 * the page as text (textContent or highlight.js's escaped output), never as raw HTML.
 */
(function () {
    "use strict";

    const workspace = document.getElementById("workspace");
    if (!workspace) {
        return;
    }
    const jobId = workspace.dataset.jobId;
    const base = "/web/jobs/" + encodeURIComponent(jobId);

    const treeBox = document.getElementById("tree");
    const searchBox = document.getElementById("tree-search");
    const compactToggle = document.getElementById("tree-compact");
    const errorsToggle = document.getElementById("tree-errors");
    const tabBar = document.getElementById("editor-tabs");
    const body = document.getElementById("editor-body");
    const methodJump = document.getElementById("method-jump");
    const panel = document.getElementById("editor-panel");
    const fullscreenButton = document.getElementById("editor-fullscreen");
    const usageBox = document.getElementById("usages");
    const usageTarget = document.getElementById("usage-target");

    /** Files larger than this are shown without colours, so the browser stays responsive. */
    const MAX_HIGHLIGHT_CHARS = 400000;

    let tree = null;
    /** Folder paths the user closed; every other folder is open. */
    const collapsed = new Set();
    /** Problem counts per file path, taken from the tree, for the dots on the tabs. */
    const markers = new Map();
    /** Open tabs in order: { path, name, view, tab, scrollTop, methods }. */
    const tabs = [];
    let active = null;

    // ---------- Tree ----------

    function loadTree() {
        treeBox.setAttribute("aria-busy", "true");
        return fetch(base + "/tree?compact=" + compactToggle.checked)
            .then(function (response) {
                if (!response.ok) {
                    throw new Error("Ağaç alınamadı (" + response.status + ")");
                }
                return response.json();
            })
            .then(function (root) {
                tree = root;
                markers.clear();
                collectMarkers(root);
                renderTree();
            })
            .catch(function (error) {
                treeBox.replaceChildren(message(error.message, "form-error"));
            })
            .finally(function () {
                treeBox.setAttribute("aria-busy", "false");
            });
    }

    function collectMarkers(node) {
        if (!node.directory) {
            markers.set(node.path, { errors: node.errors, warnings: node.warnings });
        }
        node.children.forEach(collectMarkers);
    }

    function renderTree() {
        if (!tree) {
            return;
        }
        const query = searchBox.value.trim().toLowerCase();
        const onlyProblems = errorsToggle.checked;
        const list = renderChildren(tree, query, onlyProblems);
        if (!list) {
            const text = onlyProblems && !query
                ? "Hatalı dosya yok. Bütün dosyalar temiz derlendi."
                : "Aramaya uyan dosya yok.";
            treeBox.replaceChildren(message(text, "muted small"));
            return;
        }
        treeBox.replaceChildren(list);
    }

    /** Returns a <ul> for the visible children of a folder, or null if none is visible. */
    function renderChildren(folder, query, onlyProblems) {
        const ul = document.createElement("ul");
        ul.setAttribute("role", folder.path === "" ? "presentation" : "group");
        folder.children.forEach(function (node) {
            const item = renderNode(node, query, onlyProblems);
            if (item) {
                ul.appendChild(item);
            }
        });
        return ul.children.length ? ul : null;
    }

    function renderNode(node, query, onlyProblems) {
        const filtering = query !== "" || onlyProblems;
        let childList = null;
        if (node.directory) {
            childList = renderChildren(node, query, onlyProblems);
            if (filtering && !childList) {
                return null;
            }
        } else {
            if (onlyProblems && node.errors + node.warnings === 0) {
                return null;
            }
            if (query && node.path.toLowerCase().indexOf(query) < 0) {
                return null;
            }
        }

        const li = document.createElement("li");
        li.setAttribute("role", "treeitem");
        // Files are real links, so right click "Open in new tab" and Cmd/Ctrl+click open the
        // file in a new browser tab; a plain click opens it in an editor tab on this page.
        const row = document.createElement(node.directory ? "button" : "a");
        if (node.directory) {
            row.type = "button";
        } else {
            row.href = fileLink(node.path);
        }
        row.className = "tree-row" + (node.directory ? " tree-folder" : " tree-file");
        row.title = node.directory ? node.path : node.path + " (tıklayınca editörde sekme olarak açılır)";
        row.dataset.path = node.path;

        const icon = document.createElement("span");
        icon.className = "tree-icon";
        row.appendChild(icon);
        row.appendChild(nameWithMatch(node.name, node.directory ? "" : query));
        appendMarker(row, node.errors, node.warnings);
        li.appendChild(row);

        if (node.directory) {
            // While filtering, every folder with a match stays open so the match is visible.
            const open = filtering || !collapsed.has(node.path);
            li.setAttribute("aria-expanded", String(open));
            icon.textContent = open ? "▾" : "▸";
            if (open && childList) {
                li.appendChild(childList);
            }
            row.addEventListener("click", function () {
                if (collapsed.has(node.path)) {
                    collapsed.delete(node.path);
                } else {
                    collapsed.add(node.path);
                }
                renderTree();
            });
        } else {
            icon.textContent = fileIcon(node.name);
            if (active && active.path === node.path) {
                row.classList.add("selected");
            }
            row.addEventListener("click", function (event) {
                if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0) {
                    return;
                }
                event.preventDefault();
                openFile(node.path);
            });
        }
        return li;
    }

    function fileLink(path) {
        return location.pathname + location.search + "#file=" + encodeURIComponent(path);
    }

    function nameWithMatch(name, query) {
        const span = document.createElement("span");
        span.className = "tree-name";
        const at = query ? name.toLowerCase().indexOf(query) : -1;
        if (at < 0) {
            span.textContent = name;
            return span;
        }
        span.append(name.slice(0, at));
        const mark = document.createElement("mark");
        mark.textContent = name.slice(at, at + query.length);
        span.append(mark, name.slice(at + query.length));
        return span;
    }

    function appendMarker(row, errors, warnings) {
        if (errors > 0) {
            row.appendChild(badge(errors, "tree-badge badge-error", errors + " derleme hatası"));
        } else if (warnings > 0) {
            row.appendChild(badge(warnings, "tree-badge badge-warn", warnings + " decompile uyarısı"));
        }
    }

    function badge(count, className, title) {
        const span = document.createElement("span");
        span.className = className;
        span.textContent = String(count);
        span.title = title;
        return span;
    }

    function fileIcon(name) {
        if (name.endsWith(".java")) return "J";
        if (name.endsWith(".xml")) return "<>";
        if (name.endsWith(".md")) return "M";
        if (name.endsWith(".jar")) return "▣";
        return "·";
    }

    function message(text, className) {
        const p = document.createElement("p");
        p.className = className;
        p.textContent = text;
        return p;
    }

    // ---------- Tabs and editor ----------

    /** Opens a file in a tab (or switches to it) and optionally scrolls to a line. */
    function openFile(path, line) {
        const existing = tabs.find(function (tab) { return tab.path === path; });
        if (existing) {
            activate(existing);
            if (line) {
                goToLine(existing, line);
            }
            return Promise.resolve(existing);
        }
        const entry = {
            path: path,
            name: path.slice(path.lastIndexOf("/") + 1),
            view: document.createElement("div"),
            tab: null,
            scrollTop: 0,
            methods: []
        };
        entry.view.className = "code-view";
        entry.view.appendChild(message("Yükleniyor…", "muted small editor-empty"));
        entry.tab = createTab(entry);
        tabs.push(entry);
        activate(entry);

        return fetch(base + "/file?path=" + encodeURIComponent(path))
            .then(function (response) {
                return response.text().then(function (text) {
                    if (!response.ok) {
                        throw new Error(errorText(text, response.status));
                    }
                    return text;
                });
            })
            .then(function (text) {
                renderCode(entry, text);
                return addErrorBoxes(entry).then(function () { return text; });
            })
            .then(function () {
                if (active === entry) {
                    updateMethodJump(entry);
                }
                if (line) {
                    goToLine(entry, line);
                }
                return entry;
            })
            .catch(function (error) {
                entry.view.replaceChildren(message(error.message, "form-error editor-empty"));
                return entry;
            });
    }

    function errorText(text, status) {
        try {
            const json = JSON.parse(text);
            return json.error || json.message || ("Dosya açılamadı (" + status + ")");
        } catch (ignored) {
            return "Dosya açılamadı (" + status + ")";
        }
    }

    function createTab(entry) {
        const tab = document.createElement("div");
        tab.className = "editor-tab";
        tab.setAttribute("role", "tab");
        tab.title = entry.path;

        const label = document.createElement("button");
        label.type = "button";
        label.className = "editor-tab-label";
        label.textContent = entry.name;
        const counts = markers.get(entry.path);
        if (counts && counts.errors > 0) {
            label.classList.add("has-error");
        } else if (counts && counts.warnings > 0) {
            label.classList.add("has-warn");
        }
        label.addEventListener("click", function () { activate(entry); });

        const close = document.createElement("button");
        close.type = "button";
        close.className = "editor-tab-close";
        close.textContent = "×";
        close.setAttribute("aria-label", entry.name + " sekmesini kapat");
        close.addEventListener("click", function (event) {
            event.stopPropagation();
            closeTab(entry);
        });

        // Middle click closes a tab, as in IDEs and browsers.
        tab.addEventListener("auxclick", function (event) {
            if (event.button === 1) {
                closeTab(entry);
            }
        });
        tab.append(label, close);
        tabBar.appendChild(tab);
        return tab;
    }

    function activate(entry) {
        if (active && active !== entry) {
            active.scrollTop = body.scrollTop;
        }
        active = entry;
        tabs.forEach(function (tab) {
            const selected = tab === entry;
            tab.tab.classList.toggle("active", selected);
            tab.tab.setAttribute("aria-selected", String(selected));
        });
        body.replaceChildren(entry.view);
        body.scrollTop = entry.scrollTop;
        revealTab(entry.tab);
        updateMethodJump(entry);
        // Jumping to a use keeps the list of the class the user is looking at.
        if (!keepUsagePanel) {
            showUsages(entry);
        }
        markSelectedInTree(entry.path);
        history.replaceState(null, "", "#file=" + encodeURIComponent(entry.path));
    }

    /** Scrolls the tab strip sideways so the tab is visible; the page itself never moves. */
    function revealTab(tab) {
        const left = tab.offsetLeft - tabBar.offsetLeft;
        if (left < tabBar.scrollLeft) {
            tabBar.scrollLeft = left;
        } else if (left + tab.offsetWidth > tabBar.scrollLeft + tabBar.clientWidth) {
            tabBar.scrollLeft = left + tab.offsetWidth - tabBar.clientWidth;
        }
    }

    function closeTab(entry) {
        const index = tabs.indexOf(entry);
        if (index < 0) {
            return;
        }
        tabs.splice(index, 1);
        entry.tab.remove();
        if (active !== entry) {
            return;
        }
        active = null;
        const next = tabs[index] || tabs[index - 1];
        if (next) {
            activate(next);
        } else {
            body.replaceChildren(message("Soldaki ağaçtan bir dosya seçin.", "editor-empty muted"));
            methodJump.hidden = true;
            showUsages(null);
            markSelectedInTree(null);
            history.replaceState(null, "", location.pathname + location.search);
        }
    }

    function markSelectedInTree(path) {
        treeBox.querySelectorAll(".tree-file.selected").forEach(function (row) {
            row.classList.remove("selected");
        });
        if (!path) {
            return;
        }
        treeBox.querySelectorAll(".tree-file").forEach(function (row) {
            if (row.dataset.path === path) {
                row.classList.add("selected");
            }
        });
    }

    // ---------- Code rendering ----------

    function languageOf(path) {
        const name = path.toLowerCase();
        if (name.endsWith(".java")) return "java";
        if (name.endsWith(".xml") || name.endsWith(".html") || name.endsWith(".xsd")) return "xml";
        if (name.endsWith(".json")) return "json";
        if (name.endsWith(".yml") || name.endsWith(".yaml")) return "yaml";
        if (name.endsWith(".properties")) return "properties";
        if (name.endsWith(".md")) return "markdown";
        return "plaintext";
    }

    /** highlight.js output as one HTML string per line, with spans closed and reopened at line ends. */
    function highlightedLines(code, language) {
        if (!window.hljs || code.length > MAX_HIGHLIGHT_CHARS || !window.hljs.getLanguage(language)) {
            return null;
        }
        const html = window.hljs.highlight(code, { language: language, ignoreIllegals: true }).value;
        const lines = [];
        const open = [];
        let current = "";
        const parts = html.split(/(<span[^>]*>|<\/span>|\n)/);
        parts.forEach(function (part) {
            if (part === "\n") {
                current += "</span>".repeat(open.length);
                lines.push(current);
                current = open.join("");
            } else if (part.startsWith("<span")) {
                open.push(part);
                current += part;
            } else if (part === "</span>") {
                open.pop();
                current += part;
            } else {
                current += part;
            }
        });
        lines.push(current + "</span>".repeat(open.length));
        return lines;
    }

    function renderCode(entry, text) {
        const code = text.replace(/\r\n?/g, "\n");
        const plain = code.split("\n");
        const coloured = highlightedLines(code, languageOf(entry.path));

        const table = document.createElement("div");
        table.className = "code-lines hljs";
        const fragment = document.createDocumentFragment();
        plain.forEach(function (lineText, index) {
            const row = document.createElement("div");
            row.className = "code-line";
            row.dataset.line = String(index + 1);
            const number = document.createElement("span");
            number.className = "code-ln";
            number.textContent = String(index + 1);
            const content = document.createElement("span");
            content.className = "code-text";
            if (coloured) {
                // highlight.js escapes the source; only its own <span class="hljs-…"> tags remain.
                content.innerHTML = coloured[index] || "";
            } else {
                content.textContent = lineText;
            }
            row.append(number, content);
            fragment.appendChild(row);
        });
        table.appendChild(fragment);
        entry.view.replaceChildren(table);
        entry.methods = languageOf(entry.path) === "java" ? findMethods(plain) : [];
    }

    // ---------- Jump to method ----------

    const MODIFIERS = "(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)\\s+)*";
    const TYPE_DECLARATION = new RegExp("^\\s*" + MODIFIERS + "(class|interface|enum|record|@interface)\\s+([A-Za-z_$][\\w$]*)");
    /** "[modifiers] [<T>] ReturnType name(" — group 1 is everything before the name, group 2 the name. */
    const METHOD_DECLARATION = new RegExp("^\\s*(" + MODIFIERS
        + "(?:<[^>]+>\\s*)?(?:[\\w$.]+(?:<.*>)?(?:\\[\\])*\\s+)?)([A-Za-z_$][\\w$]*)\\s*\\(");
    const KEYWORDS = new Set(["if", "for", "while", "switch", "catch", "return", "new", "else", "throw",
        "synchronized", "try", "do", "super", "this"]);

    /** Classes, constructors and methods of a Java file, with their line numbers. */
    function findMethods(lines) {
        const found = [];
        const typeNames = [];
        lines.forEach(function (line, index) {
            const trimmed = line.trim();
            if (trimmed === "" || trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return;
            }
            const type = TYPE_DECLARATION.exec(line);
            if (type) {
                typeNames.push(type[2]);
                found.push({ line: index + 1, label: type[1] + " " + type[2], type: true });
                return;
            }
            const method = METHOD_DECLARATION.exec(line);
            if (!method || KEYWORDS.has(method[2]) || method[1].indexOf("=") >= 0) {
                return;
            }
            const before = method[1].trim();
            const firstWord = before.split(/\s+/)[0];
            // A call such as "return foo(x);" or "list.add(x);" has no return type in front.
            const hasReturnType = before !== "" && !KEYWORDS.has(firstWord);
            const isConstructor = before !== "" && typeNames.indexOf(method[2]) >= 0;
            if (hasReturnType || isConstructor) {
                found.push({ line: index + 1, label: method[2] + "()", type: false });
            }
        });
        return found;
    }

    function updateMethodJump(entry) {
        if (!entry.methods.length) {
            methodJump.hidden = true;
            return;
        }
        const first = document.createElement("option");
        first.value = "";
        first.textContent = "Metoda atla… (" + entry.methods.filter(function (m) { return !m.type; }).length + ")";
        const options = [first];
        entry.methods.forEach(function (method) {
            const option = document.createElement("option");
            option.value = String(method.line);
            option.textContent = (method.type ? "" : "   ") + method.label + "  · " + method.line;
            options.push(option);
        });
        methodJump.replaceChildren.apply(methodJump, options);
        methodJump.value = "";
        methodJump.hidden = false;
    }

    methodJump.addEventListener("change", function () {
        if (active && methodJump.value) {
            goToLine(active, Number(methodJump.value));
        }
        methodJump.value = "";
    });

    /** Scrolls only the editor (never the page) so the line sits near the top, then flashes it. */
    function goToLine(entry, line) {
        const row = entry.view.querySelector('.code-line[data-line="' + Number(line) + '"]');
        if (!row || active !== entry) {
            return;
        }
        body.scrollTop = Math.max(0, row.offsetTop - body.clientHeight / 4);
        row.classList.remove("flash");
        void row.offsetWidth;
        row.classList.add("flash");
    }

    // ---------- Inline javac errors ----------

    /** Puts a red box with the javac message right under each line that has an error. */
    function addErrorBoxes(entry) {
        const counts = markers.get(entry.path);
        if (!counts || counts.errors === 0) {
            return Promise.resolve();
        }
        return fetch(base + "/errors?path=" + encodeURIComponent(entry.path))
            .then(function (response) { return response.ok ? response.json() : []; })
            .then(function (errors) {
                errors.forEach(function (error) {
                    const row = entry.view.querySelector('.code-line[data-line="' + Number(error.line) + '"]');
                    if (!row) {
                        return;
                    }
                    row.classList.add("has-error");
                    const box = document.createElement("div");
                    box.className = "code-error-box";
                    box.setAttribute("role", "note");
                    const where = document.createElement("span");
                    where.className = "code-error-where";
                    where.textContent = "javac · satır " + error.line + (error.column ? ", sütun " + error.column : "");
                    const text = document.createElement("span");
                    text.className = "code-error-text";
                    text.textContent = error.message;
                    box.append(where, text);
                    // Several errors on one line are stacked in order under it.
                    let after = row;
                    while (after.nextElementSibling && after.nextElementSibling.classList.contains("code-error-box")) {
                        after = after.nextElementSibling;
                    }
                    after.after(box);
                });
                entry.errorLines = errors.map(function (error) { return error.line; });
            })
            .catch(function () { /* the code stays readable without the boxes */ });
    }

    // ---------- "Nerede Kullanılmış?" ----------

    const USAGE_GROUPS = [
        { kind: "IMPORT", label: "IMPORT" },
        { kind: "FIELD", label: "ALAN ENJEKSİYONU" },
        { kind: "CALL", label: "METOT ÇAĞRISI" }
    ];
    let usageRequest = 0;
    let keepUsagePanel = false;

    function showUsages(entry) {
        const request = ++usageRequest;
        if (!entry || !entry.path.endsWith(".java")) {
            usageTarget.textContent = "";
            usageBox.replaceChildren(message(entry
                ? "Kullanım araması yalnızca .java dosyaları için yapılır."
                : "Bir .java dosyası açın; sınıfın diğer dosyalardaki kullanımları burada listelenir.", "muted small"));
            return;
        }
        if (entry.usages) {
            renderUsages(entry.usages);
            return;
        }
        usageTarget.textContent = entry.name.replace(/\.java$/, "");
        usageBox.replaceChildren(message("Aranıyor…", "muted small"));
        fetch(base + "/usages?path=" + encodeURIComponent(entry.path))
            .then(function (response) {
                if (!response.ok) {
                    throw new Error("Kullanımlar alınamadı (" + response.status + ")");
                }
                return response.json();
            })
            .then(function (report) {
                entry.usages = report;
                if (request === usageRequest) {
                    renderUsages(report);
                }
            })
            .catch(function (error) {
                if (request === usageRequest) {
                    usageBox.replaceChildren(message(error.message, "form-error"));
                }
            });
    }

    function renderUsages(report) {
        usageTarget.textContent = report.className;
        if (!report.usages.length) {
            usageBox.replaceChildren(message("Bu sınıf projedeki diğer dosyalarda kullanılmıyor.", "muted small"));
            return;
        }
        const parts = [];
        USAGE_GROUPS.forEach(function (group) {
            const items = report.usages.filter(function (usage) { return usage.kind === group.kind; });
            const section = document.createElement("section");
            section.className = "usage-group";
            const heading = document.createElement("h3");
            heading.className = "usage-heading";
            heading.textContent = group.label + " ";
            const count = document.createElement("span");
            count.className = "pill pill-info";
            count.textContent = String(items.length);
            heading.appendChild(count);
            section.appendChild(heading);
            if (!items.length) {
                section.appendChild(message("Yok", "muted small"));
            }
            items.forEach(function (usage) {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "usage-item";
                button.title = usage.path + ":" + usage.line;
                const where = document.createElement("span");
                where.className = "usage-where mono";
                where.textContent = usage.path.slice(usage.path.lastIndexOf("/") + 1) + ":" + usage.line;
                const code = document.createElement("code");
                code.className = "usage-snippet";
                code.textContent = usage.snippet;
                button.append(where, code);
                button.addEventListener("click", function () {
                    keepUsagePanel = true;
                    try {
                        openFile(usage.path, usage.line);
                    } finally {
                        keepUsagePanel = false;
                    }
                    usageBox.querySelectorAll(".usage-item.current").forEach(function (item) {
                        item.classList.remove("current");
                    });
                    button.classList.add("current");
                });
                section.appendChild(button);
            });
            parts.push(section);
        });
        if (report.truncated) {
            parts.push(message("İlk 500 kullanım gösteriliyor.", "muted small"));
        }
        usageBox.replaceChildren.apply(usageBox, parts);
    }

    // ---------- Full screen ----------

    const FULLSCREEN_TITLE = fullscreenButton.title;

    function setFullscreen(on) {
        panel.classList.toggle("fullscreen", on);
        document.body.classList.toggle("editor-fullscreen-open", on);
        fullscreenButton.setAttribute("aria-pressed", String(on));
        // A visible way out: in Safari's own full screen, Esc also leaves Safari's full screen,
        // which a web page cannot prevent.
        fullscreenButton.textContent = on ? "✕ Tam ekrandan çık" : "⛶";
        fullscreenButton.title = on ? "Editörü küçült" : FULLSCREEN_TITLE;
        body.focus({ preventScroll: true });
    }

    fullscreenButton.addEventListener("click", function () {
        setFullscreen(!panel.classList.contains("fullscreen"));
    });

    document.addEventListener("keydown", function (event) {
        if (panel.closest("[hidden]")) {
            return;
        }
        if (event.key === "F11") {
            // The browser's own full screen would show the whole page; we enlarge only the editor.
            event.preventDefault();
            setFullscreen(!panel.classList.contains("fullscreen"));
        } else if (event.key === "Escape" && panel.classList.contains("fullscreen")) {
            setFullscreen(false);
        }
    });

    // ---------- Wiring ----------

    let searchTimer = null;
    searchBox.addEventListener("input", function () {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(renderTree, 120);
    });
    compactToggle.addEventListener("change", function () {
        collapsed.clear();
        window.addEventListener("hashchange", function () {
        const match = /^#file=([^&]+)(?:&line=(\d+))?/.exec(location.hash);
        if (match && (!active || active.path !== decodeURIComponent(match[1]) || match[2])) {
            openFile(decodeURIComponent(match[1]), match[2] ? Number(match[2]) : undefined);
        }
    });

    loadTree().then(function () {
            if (active) {
                markSelectedInTree(active.path);
            }
        });
    });
    errorsToggle.addEventListener("change", renderTree);

    /** Later steps (error list, "Nerede Kullanılmış?") open files through this. */
    /** Loads a file again after the project changed (tab 2 swapped a class), keeping the scroll. */
    function reloadFile(path) {
        const entry = tabs.find(function (tab) { return tab.path === path; });
        if (!entry) {
            return Promise.resolve();
        }
        entry.usages = null;
        const scrollTop = active === entry ? body.scrollTop : entry.scrollTop;
        return fetch(base + "/file?path=" + encodeURIComponent(path))
            .then(function (response) { return response.ok ? response.text() : Promise.reject(); })
            .then(function (text) {
                renderCode(entry, text);
                return addErrorBoxes(entry);
            })
            .then(function () {
                if (active === entry) {
                    body.scrollTop = scrollTop;
                    updateMethodJump(entry);
                }
            })
            .catch(function () { /* the old text stays */ });
    }

    /** Reloads the tree (new error counts) and the tab dots after the project changed. */
    function refresh(changedPath) {
        return loadTree().then(function () {
            tabs.forEach(function (entry) {
                const label = entry.tab.querySelector(".editor-tab-label");
                const counts = markers.get(entry.path);
                label.classList.toggle("has-error", Boolean(counts && counts.errors > 0));
                label.classList.toggle("has-warn", Boolean(counts && counts.errors === 0 && counts.warnings > 0));
            });
            if (active) {
                markSelectedInTree(active.path);
            }
            return changedPath ? reloadFile(changedPath) : undefined;
        });
    }

    window.PhoenixEditor = {
        openFile: openFile,
        refresh: refresh,
        highlightedLines: highlightedLines,
        languageOf: languageOf
    };

    loadTree().then(function () {
        const match = /^#file=([^&]+)(?:&line=(\d+))?/.exec(location.hash);
        if (match) {
            openFile(decodeURIComponent(match[1]), match[2] ? Number(match[2]) : undefined);
        }
    });
})();
