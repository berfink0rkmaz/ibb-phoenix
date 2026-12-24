/*
 * Tab 3 of the studio: the JAR's libraries in one table. The pills filter by status, the
 * search box by name, and each row's button puts a ready Maven <dependency> block on the
 * clipboard. Everything from the server is put on the page as text, never as HTML.
 */
(function () {
    "use strict";

    const workspace = document.getElementById("workspace");
    const panel = document.getElementById("tab-deps");
    const tabButton = document.getElementById("tab-button-deps");
    if (!workspace || !panel || !tabButton) {
        return;
    }
    const url = "/web/jobs/" + encodeURIComponent(workspace.dataset.jobId) + "/dependencies";

    const rowsBody = document.getElementById("deps-rows");
    const status = document.getElementById("deps-status");
    const search = document.getElementById("deps-search");
    const copyAll = document.getElementById("deps-copy-all");
    const pills = Array.from(panel.querySelectorAll(".pill[data-filter]"));

    const CATEGORY = {
        ARTIFACTORY: { dot: "dep-found", label: "Artifactory FOUND" },
        BOM_POM: { dot: "dep-bom", label: "BOM / POM ile tamamlandı" },
        LIB: { dot: "dep-unverified", label: "lib/ klasörüne alındı" },
        UNRESOLVED: { dot: "dep-missing", label: "Çözülemedi" }
    };

    let table = null;
    let loading = false;
    let filter = "ALL";

    tabButton.addEventListener("click", function () {
        if (!table && !loading) {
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
            render();
        });
    });

    search.addEventListener("input", render);

    copyAll.addEventListener("click", function () {
        const blocks = visibleRows().map(function (row) { return row.dependencyXml; })
            .filter(function (xml) { return xml; });
        if (blocks.length === 0) {
            status.textContent = "Görünen satırlarda kopyalanacak <dependency> bloğu yok.";
            return;
        }
        copyText(blocks.join("\n")).then(function () {
            status.textContent = blocks.length + " <dependency> bloğu panoya kopyalandı.";
        }, function () {
            status.textContent = "Panoya kopyalanamadı. Tarayıcı izin vermedi.";
        });
    });

    function load() {
        loading = true;
        status.textContent = "Kütüphaneler yükleniyor…";
        fetch(url).then(function (response) {
            return response.json().catch(function () { return {}; }).then(function (data) {
                if (!response.ok) {
                    throw new Error(data.error || data.message || ("İstek başarısız (" + response.status + ")"));
                }
                return data;
            });
        }).then(function (data) {
            table = data;
            let total = 0;
            Object.keys(CATEGORY).forEach(function (key) {
                const count = (data.counts && data.counts[key]) || 0;
                total += count;
                panel.querySelector('[data-count="' + key + '"]').textContent = String(count);
            });
            panel.querySelector('[data-count="ALL"]').textContent = String(total);
            render();
        }).catch(function (error) {
            status.textContent = "Kütüphaneler alınamadı: " + error.message;
        }).finally(function () {
            loading = false;
        });
    }

    function visibleRows() {
        if (!table) {
            return [];
        }
        const query = search.value.trim().toLowerCase();
        return table.rows.filter(function (row) {
            if (filter !== "ALL" && row.category !== filter) {
                return false;
            }
            if (!query) {
                return true;
            }
            const haystack = [row.gav, row.groupId, row.artifactId, row.libPath]
                .concat(row.jarEntries || []).concat(row.classPackages || [])
                .filter(Boolean).join(" ").toLowerCase();
            return haystack.indexOf(query) !== -1;
        });
    }

    function render() {
        if (!table) {
            return;
        }
        const rows = visibleRows();
        rowsBody.replaceChildren.apply(rowsBody, rows.map(renderRow));
        if (table.rows.length === 0) {
            status.textContent = "Bu JAR'da kütüphane bulunmadı.";
        } else if (rows.length === 0) {
            status.textContent = "Bu süzgece uyan kütüphane yok.";
        } else {
            status.textContent = rows.length + " / " + table.rows.length + " kütüphane gösteriliyor.";
        }
    }

    function renderRow(row) {
        const tr = document.createElement("tr");
        tr.dataset.category = row.category;

        const name = cell(tr);
        const title = el("span", "mono", row.groupId && row.artifactId
            ? row.groupId + ":" + row.artifactId
            : fileName((row.jarEntries || [])[0]) || (row.classPackages || [])[0] || "—");
        name.appendChild(title);
        const where = row.libPath ? row.libPath
            : (row.jarEntries && row.jarEntries.length ? row.jarEntries.join(", ")
                : (row.classPackages && row.classPackages.length ? "paketler: " + row.classPackages.join(", ") : ""));
        if (where) {
            name.appendChild(el("span", "sub mono", where));
        }

        cell(tr).appendChild(el("span", "mono", row.version || "—"));
        cell(tr).textContent = row.versionSource || (row.version ? "—" : "sürüm bilinmiyor");

        const kind = CATEGORY[row.category] || CATEGORY.UNRESOLVED;
        const tag = el("span", "status-tag", "");
        tag.appendChild(el("span", "dot " + kind.dot, ""));
        tag.appendChild(document.createTextNode(kind.label));
        cell(tr).appendChild(tag);

        const check = cell(tr);
        check.appendChild(document.createTextNode(row.statusLabel || "—"));
        if (row.checkedUrl && /^https?:\/\//i.test(row.checkedUrl)) {
            const link = el("a", "sub mono", row.checkedUrl);
            link.href = row.checkedUrl;
            link.target = "_blank";
            link.rel = "noopener noreferrer";
            check.appendChild(link);
        }
        if (row.detail) {
            check.appendChild(el("span", "sub", row.detail));
        }

        const actions = cell(tr);
        if (row.dependencyXml) {
            const button = el("button", "icon-button small deps-copy", "Kopyala");
            button.type = "button";
            button.title = "Bu kütüphanenin Maven <dependency> bloğunu panoya kopyala:\n\n" + row.dependencyXml;
            button.addEventListener("click", function () {
                copyText(row.dependencyXml).then(function () {
                    button.textContent = "✓ Kopyalandı";
                    button.classList.add("copied");
                    status.textContent = (row.gav || row.libPath) + " için <dependency> bloğu panoya kopyalandı.";
                    setTimeout(function () {
                        button.textContent = "Kopyala";
                        button.classList.remove("copied");
                    }, 1600);
                }, function () {
                    status.textContent = "Panoya kopyalanamadı. Tarayıcı izin vermedi.";
                });
            });
            actions.appendChild(button);
        } else {
            actions.appendChild(el("span", "muted small", "koordinat yok"));
        }
        return tr;
    }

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

    function fileName(path) {
        return path ? path.substring(path.lastIndexOf("/") + 1) : "";
    }
})();
