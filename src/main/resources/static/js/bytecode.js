/*
 * Tab 4 of the studio: what ASM read from each application class. A band on top lists the
 * class files that could not be read, the table opens a class's details in a drawer on the
 * right, and the package map links the application's packages to the libraries they use.
 * The map is plain SVG drawn here (no CDN). Server text is always set as text, never as HTML.
 */
(function () {
    "use strict";

    const workspace = document.getElementById("workspace");
    const panel = document.getElementById("tab-bytecode");
    const tabButton = document.getElementById("tab-button-bytecode");
    if (!workspace || !panel || !tabButton) {
        return;
    }
    const url = "/web/jobs/" + encodeURIComponent(workspace.dataset.jobId) + "/bytecode";
    const SVG = "http://www.w3.org/2000/svg";

    const band = document.getElementById("bytecode-band");
    const rowsBody = document.getElementById("bytecode-rows");
    const status = document.getElementById("bytecode-status");
    const search = document.getElementById("bytecode-search");
    const innerToggle = document.getElementById("bytecode-inner");
    const tableView = document.getElementById("bytecode-table-view");
    const mapView = document.getElementById("bytecode-map-view");
    const mapWrap = document.getElementById("package-map");
    const drawer = document.getElementById("class-drawer");
    const drawerTitle = document.getElementById("class-drawer-title");
    const drawerBody = document.getElementById("class-drawer-body");
    const viewButtons = Array.from(panel.querySelectorAll(".bytecode-switch .pill"));

    let data = null;
    let loading = false;
    let packageFilter = null;
    let selected = null;
    let mapDrawn = false;

    tabButton.addEventListener("click", function () {
        if (!data && !loading) {
            load();
        }
    });

    viewButtons.forEach(function (button) {
        button.addEventListener("click", function () {
            showView(button.dataset.view);
        });
    });

    search.addEventListener("input", renderTable);
    innerToggle.addEventListener("change", renderTable);
    document.getElementById("class-drawer-close").addEventListener("click", closeDrawer);
    document.addEventListener("keydown", function (event) {
        if (event.key === "Escape" && !drawer.hidden && !panel.hidden) {
            closeDrawer();
        }
    });
    window.addEventListener("resize", function () {
        if (data && mapDrawn && !mapView.hidden) {
            drawMap();
        }
    });

    function load() {
        loading = true;
        fetch(url).then(function (response) {
            return response.json().catch(function () { return {}; }).then(function (body) {
                if (!response.ok) {
                    throw new Error(body.error || body.message || ("İstek başarısız (" + response.status + ")"));
                }
                return body;
            });
        }).then(function (body) {
            data = body;
            renderBand();
            renderTable();
        }).catch(function (error) {
            status.textContent = "Bytecode analizi alınamadı: " + error.message;
        }).finally(function () {
            loading = false;
        });
    }

    function showView(name) {
        viewButtons.forEach(function (button) {
            const on = button.dataset.view === name;
            button.classList.toggle("active", on);
            button.setAttribute("aria-pressed", String(on));
        });
        tableView.hidden = name !== "table";
        mapView.hidden = name !== "map";
        if (name === "map" && data) {
            drawMap();
        }
    }

    // ---------- Warning band ----------

    function renderBand() {
        band.hidden = false;
        band.replaceChildren();
        const unreadable = data.unreadable || [];
        if (unreadable.length === 0) {
            band.className = "bytecode-band ok";
            band.textContent = "✓ " + data.classes.length + " .class dosyasının hepsi ASM ile okundu; bozuk sınıf yok.";
            return;
        }
        band.className = "bytecode-band warn";
        const title = document.createElement("strong");
        title.textContent = "⚠ " + unreadable.length + " .class dosyası okunamadı. ";
        band.appendChild(title);
        band.appendChild(document.createTextNode(
            "Bu sınıflar analizden çıkarıldı; bytecode'ları bozuk veya desteklenmeyen bir biçimde olabilir."));
        const list = document.createElement("ul");
        unreadable.forEach(function (item) {
            const li = document.createElement("li");
            li.appendChild(el("span", "mono", item.jarEntry || item.className));
            li.appendChild(document.createTextNode(" — " + (item.reason || "nedeni bilinmiyor")));
            list.appendChild(li);
        });
        band.appendChild(list);
    }

    // ---------- Class table ----------

    function visibleClasses() {
        const query = search.value.trim().toLowerCase();
        const showInner = innerToggle.checked;
        return data.classes.filter(function (row) {
            if (!showInner && !row.topLevel) {
                return false;
            }
            if (packageFilter !== null && row.packageName !== packageFilter) {
                return false;
            }
            if (!query) {
                return true;
            }
            const haystack = [row.className].concat(row.annotations)
                .concat(row.libraries.map(function (item) { return item.packageName + " " + (item.library || ""); }))
                .join(" ").toLowerCase();
            return haystack.indexOf(query) !== -1;
        });
    }

    function renderTable() {
        if (!data) {
            return;
        }
        const rows = visibleClasses();
        rowsBody.replaceChildren.apply(rowsBody, rows.map(renderRow));
        status.replaceChildren(document.createTextNode(rows.length + " sınıf gösteriliyor."));
        if (packageFilter !== null) {
            const chip = el("button", "icon-button small", "Paket: " + (packageFilter || "(varsayılan)") + " ✕");
            chip.type = "button";
            chip.title = "Paket süzgecini kaldır";
            chip.style.marginLeft = "8px";
            chip.addEventListener("click", function () {
                packageFilter = null;
                renderTable();
            });
            status.appendChild(chip);
        }
    }

    function renderRow(row) {
        const tr = document.createElement("tr");
        tr.tabIndex = 0;
        if (selected === row.className) {
            tr.classList.add("selected");
        }

        const name = cell(tr);
        name.appendChild(el("span", "mono", row.simpleName));
        name.appendChild(el("span", "sub mono", row.packageName || "(varsayılan paket)"));

        const version = cell(tr);
        version.appendChild(el("span", "", row.javaVersion));
        version.appendChild(el("span", "sub", "major " + row.majorVersion));

        const annotations = cell(tr);
        if (row.annotations.length === 0) {
            annotations.appendChild(el("span", "muted", "—"));
        }
        row.annotations.slice(0, 3).forEach(function (annotation) {
            annotations.appendChild(el("span", "chip", "@" + simple(annotation)));
        });
        if (row.annotations.length > 3) {
            annotations.appendChild(el("span", "muted small", "+" + (row.annotations.length - 3)));
        }

        const libraries = cell(tr);
        libraries.textContent = row.libraries.length === 0 ? "—" : String(row.libraries.length);

        tr.addEventListener("click", function () { openDrawer(row, tr); });
        tr.addEventListener("keydown", function (event) {
            if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                openDrawer(row, tr);
            }
        });
        return tr;
    }

    // ---------- Drawer ----------

    function openDrawer(row, tr) {
        selected = row.className;
        rowsBody.querySelectorAll("tr.selected").forEach(function (other) { other.classList.remove("selected"); });
        if (tr) {
            tr.classList.add("selected");
        }
        drawerTitle.textContent = row.className;
        drawerBody.replaceChildren();

        const facts = document.createElement("section");
        facts.appendChild(el("h3", "", "Bytecode"));
        const dl = document.createElement("dl");
        addFact(dl, "Sürüm", row.javaVersion + " (class major " + row.majorVersion + ")");
        addFact(dl, "Arşiv içi yol", row.jarEntry || "bilinmiyor");
        addFact(dl, "Paket", row.packageName || "(varsayılan paket)");
        addFact(dl, "Tür", row.topLevel ? "üst düzey sınıf" : "iç sınıf");
        facts.appendChild(dl);
        if (row.sourceFile && window.PhoenixEditor) {
            const open = el("button", "icon-button small", "Kod Stüdyosu'nda aç →");
            open.type = "button";
            open.style.marginTop = "8px";
            open.addEventListener("click", function () {
                document.getElementById("tab-button-code").click();
                window.PhoenixEditor.openFile(row.sourceFile);
            });
            facts.appendChild(open);
        }
        drawerBody.appendChild(facts);

        const annotations = document.createElement("section");
        annotations.appendChild(el("h3", "", "Annotation'lar (" + row.annotations.length + ")"));
        annotations.appendChild(list(row.annotations.map(function (annotation) { return "@" + annotation; }),
            "Bu sınıfta annotation yok."));
        drawerBody.appendChild(annotations);

        const external = document.createElement("section");
        external.appendChild(el("h3", "", "Dış paketler (" + row.libraries.length + ")"));
        if (row.libraries.length === 0) {
            external.appendChild(el("p", "muted", "Bu sınıf JDK dışında bir paket kullanmıyor."));
        } else {
            const ul = document.createElement("ul");
            row.libraries.forEach(function (item) {
                const li = document.createElement("li");
                li.appendChild(el("span", "mono", item.packageName));
                li.appendChild(el("span", "sub", item.library ? "→ " + item.library : "→ kütüphanesi bilinmiyor"));
                ul.appendChild(li);
            });
            external.appendChild(ul);
        }
        drawerBody.appendChild(external);

        drawer.hidden = false;
        document.getElementById("class-drawer-close").focus();
    }

    function closeDrawer() {
        drawer.hidden = true;
        const row = rowsBody.querySelector("tr.selected");
        if (row) {
            row.focus();
        }
    }

    function addFact(dl, label, value) {
        dl.appendChild(el("dt", "", label));
        dl.appendChild(el("dd", "mono", value));
    }

    function list(items, empty) {
        if (items.length === 0) {
            return el("p", "muted", empty);
        }
        const ul = document.createElement("ul");
        items.forEach(function (item) { ul.appendChild(el("li", "mono", item)); });
        return ul;
    }

    // ---------- Package map ----------

    function drawMap() {
        mapDrawn = true;
        const map = data.map;
        mapWrap.replaceChildren();
        if (map.links.length === 0) {
            mapWrap.appendChild(el("p", "muted small", "Uygulama sınıfları JDK dışında bir paket kullanmıyor; çizilecek bağlantı yok."));
            mapWrap.firstChild.style.padding = "12px";
            return;
        }
        const width = Math.max(760, mapWrap.clientWidth - 2);
        const boxWidth = Math.min(340, Math.floor((width - 200) / 2));
        const rowHeight = 30;
        const top = 40;
        const leftX = 16;
        const rightX = width - 16 - boxWidth;
        const rows = Math.max(map.packages.length, map.libraries.length);
        const height = top + rows * rowHeight + 16;
        const maxChars = Math.floor((boxWidth - 50) / 7.2);

        const svg = document.createElementNS(SVG, "svg");
        svg.setAttribute("class", "package-map");
        svg.setAttribute("width", String(width));
        svg.setAttribute("height", String(height));
        svg.setAttribute("viewBox", "0 0 " + width + " " + height);
        svg.setAttribute("role", "img");
        svg.setAttribute("aria-label", map.packages.length + " uygulama paketi ve " + map.libraries.length + " kütüphane arasındaki bağlantılar");

        heading(svg, leftX, "Uygulama paketleri (" + map.packages.length + ")");
        heading(svg, rightX, "Kütüphaneler (" + map.libraries.length + ")");

        const positions = {};
        const offsetLeft = Math.max(0, (rows - map.packages.length) * rowHeight / 2);
        const offsetRight = Math.max(0, (rows - map.libraries.length) * rowHeight / 2);
        map.packages.forEach(function (node, i) {
            positions["p:" + node.id] = top + offsetLeft + i * rowHeight + rowHeight / 2;
        });
        map.libraries.forEach(function (node, i) {
            positions["l:" + node.id] = top + offsetRight + i * rowHeight + rowHeight / 2;
        });

        const maxLink = map.links.reduce(function (max, link) { return Math.max(max, link.classes); }, 1);
        const known = {};
        map.libraries.forEach(function (node) { known[node.id] = node.known; });
        const linkLayer = document.createElementNS(SVG, "g");
        const linkElements = map.links.map(function (link) {
            const y1 = positions["p:" + link.from];
            const y2 = positions["l:" + link.to];
            const x1 = leftX + boxWidth;
            const x2 = rightX;
            const mid = (x1 + x2) / 2;
            const path = document.createElementNS(SVG, "path");
            path.setAttribute("d", "M" + x1 + "," + y1 + " C" + mid + "," + y1 + " " + mid + "," + y2 + " " + x2 + "," + y2);
            path.setAttribute("class", "map-link" + (known[link.to] ? "" : " unknown"));
            path.setAttribute("stroke-width", String(1 + 5 * Math.sqrt(link.classes / maxLink)));
            const title = document.createElementNS(SVG, "title");
            title.textContent = link.from + " → " + link.to + ": " + link.classes + " sınıf";
            path.appendChild(title);
            path.dataset.from = link.from;
            path.dataset.to = link.to;
            linkLayer.appendChild(path);
            return path;
        });
        svg.appendChild(linkLayer);

        let locked = null;
        function focus(kind, id) {
            if (!kind) {
                svg.classList.remove("focused");
                svg.querySelectorAll(".active").forEach(function (item) { item.classList.remove("active"); });
                return;
            }
            svg.classList.add("focused");
            svg.querySelectorAll(".active").forEach(function (item) { item.classList.remove("active"); });
            const related = {};
            related[kind + ":" + id] = true;
            linkElements.forEach(function (path) {
                const hit = kind === "p" ? path.dataset.from === id : path.dataset.to === id;
                if (hit) {
                    path.classList.add("active");
                    related["p:" + path.dataset.from] = true;
                    related["l:" + path.dataset.to] = true;
                }
            });
            svg.querySelectorAll(".map-node").forEach(function (node) {
                if (related[node.dataset.key]) {
                    node.classList.add("active");
                }
            });
        }

        function node(kind, item, x) {
            const g = document.createElementNS(SVG, "g");
            g.setAttribute("class", "map-node " + (kind === "p" ? "package" : "library") + (item.known ? "" : " unknown"));
            g.setAttribute("tabindex", "0");
            g.dataset.key = kind + ":" + item.id;
            const y = positions[kind + ":" + item.id];
            const rect = document.createElementNS(SVG, "rect");
            rect.setAttribute("x", String(x));
            rect.setAttribute("y", String(y - 11));
            rect.setAttribute("width", String(boxWidth));
            rect.setAttribute("height", "22");
            g.appendChild(rect);
            const label = document.createElementNS(SVG, "text");
            label.setAttribute("x", String(x + 8));
            label.setAttribute("y", String(y));
            label.textContent = shorten(item.id, maxChars);
            g.appendChild(label);
            const count = document.createElementNS(SVG, "text");
            count.setAttribute("class", "map-count");
            count.setAttribute("x", String(x + boxWidth - 8));
            count.setAttribute("y", String(y));
            count.setAttribute("text-anchor", "end");
            count.textContent = String(item.classes);
            g.appendChild(count);
            const title = document.createElementNS(SVG, "title");
            title.textContent = kind === "p"
                ? item.id + " (" + item.classes + " sınıf). Çift tıklayınca tablo bu pakete süzülür."
                : item.id + (item.known ? "" : " — katalogda bu paketi açıklayan kütüphane yok") + " (" + item.classes + " sınıf kullanıyor)";
            g.appendChild(title);

            g.addEventListener("mouseenter", function () { if (!locked) { focus(kind, item.id); } });
            g.addEventListener("mouseleave", function () { if (!locked) { focus(null); } });
            g.addEventListener("click", function () {
                locked = locked === g.dataset.key ? null : g.dataset.key;
                focus(locked ? kind : null, item.id);
            });
            g.addEventListener("keydown", function (event) {
                if (event.key === "Enter") {
                    if (kind === "p") {
                        filterToPackage(item.id);
                    } else {
                        g.dispatchEvent(new MouseEvent("click"));
                    }
                }
            });
            if (kind === "p") {
                g.addEventListener("dblclick", function () { filterToPackage(item.id); });
            }
            svg.appendChild(g);
        }

        map.packages.forEach(function (item) { node("p", item, leftX); });
        map.libraries.forEach(function (item) { node("l", item, rightX); });
        mapWrap.appendChild(svg);
    }

    function heading(svg, x, text) {
        const label = document.createElementNS(SVG, "text");
        label.setAttribute("class", "map-heading");
        label.setAttribute("x", String(x));
        label.setAttribute("y", "20");
        label.textContent = text;
        svg.appendChild(label);
    }

    function filterToPackage(id) {
        packageFilter = id === "(varsayılan paket)" ? "" : id;
        search.value = "";
        showView("table");
        renderTable();
    }

    // ---------- Helpers ----------

    function shorten(text, max) {
        return text.length <= max ? text : "…" + text.substring(text.length - max + 1);
    }

    function simple(name) {
        return name.substring(name.lastIndexOf(".") + 1);
    }

    function cell(tr) {
        const td = document.createElement("td");
        tr.appendChild(td);
        return td;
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
