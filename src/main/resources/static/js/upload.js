// Drag & drop upload stage and the "recent projects" card.
(function () {
    'use strict';

    var MAX_BYTES = 200 * 1024 * 1024;

    var form = document.getElementById('upload-form');
    if (!form) { return; }
    var dropZone = document.getElementById('drop-zone');
    var fileInput = document.getElementById('file-input');
    var emptyView = document.getElementById('drop-empty');
    var infoView = document.getElementById('file-info');
    var nameEl = document.getElementById('file-name');
    var sizeEl = document.getElementById('file-size');
    var shaEl = document.getElementById('file-sha');
    var changeButton = document.getElementById('file-change');
    var startButton = document.getElementById('start-button');
    var errorEl = document.getElementById('upload-error');

    var selectedFile = null;

    function formatSize(bytes) {
        if (bytes < 1024) { return bytes + ' B'; }
        if (bytes < 1024 * 1024) { return (bytes / 1024).toFixed(1) + ' KB'; }
        return (bytes / 1024 / 1024).toFixed(1) + ' MB';
    }

    function showError(message) {
        errorEl.textContent = message;
        errorEl.hidden = !message;
    }

    // SHA-256 is computed in the browser when it allows it (https or localhost);
    // the server computes it again in any case and shows it in the progress window.
    function computeSha256(file) {
        if (!window.crypto || !window.crypto.subtle || !window.isSecureContext) {
            shaEl.textContent = 'sunucuda hesaplanacak';
            return;
        }
        shaEl.textContent = 'hesaplanıyor…';
        file.arrayBuffer()
            .then(function (buffer) { return window.crypto.subtle.digest('SHA-256', buffer); })
            .then(function (digest) {
                if (selectedFile !== file) { return; }
                var hex = Array.from(new Uint8Array(digest)).map(function (b) {
                    return b.toString(16).padStart(2, '0');
                }).join('');
                shaEl.textContent = hex;
                shaEl.title = hex;
            })
            .catch(function () { shaEl.textContent = 'sunucuda hesaplanacak'; });
    }

    function selectFile(file) {
        showError('');
        if (!file) { return; }
        if (!/\.jar$/i.test(file.name)) {
            showError('Yalnızca .jar dosyası yüklenebilir.');
            return;
        }
        if (file.size === 0) {
            showError('Dosya boş.');
            return;
        }
        if (file.size > MAX_BYTES) {
            showError('Dosya 200 MB sınırını aşıyor (' + formatSize(file.size) + ').');
            return;
        }
        selectedFile = file;
        nameEl.textContent = file.name;
        sizeEl.textContent = formatSize(file.size);
        emptyView.hidden = true;
        infoView.hidden = false;
        startButton.disabled = false;
        computeSha256(file);
    }

    function pickFile() { fileInput.click(); }

    dropZone.addEventListener('click', function (event) {
        if (!selectedFile || event.target === changeButton) { pickFile(); }
    });
    dropZone.addEventListener('keydown', function (event) {
        if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            pickFile();
        }
    });
    fileInput.addEventListener('change', function () {
        selectFile(fileInput.files[0]);
        fileInput.value = '';
    });
    ['dragenter', 'dragover'].forEach(function (name) {
        dropZone.addEventListener(name, function (event) {
            event.preventDefault();
            dropZone.classList.add('dragging');
        });
    });
    ['dragleave', 'drop'].forEach(function (name) {
        dropZone.addEventListener(name, function (event) {
            event.preventDefault();
            dropZone.classList.remove('dragging');
        });
    });
    dropZone.addEventListener('drop', function (event) {
        var files = event.dataTransfer && event.dataTransfer.files;
        if (files && files.length > 0) { selectFile(files[0]); }
    });
    // A file dropped next to the zone must not make the browser open it.
    window.addEventListener('dragover', function (event) { event.preventDefault(); });
    window.addEventListener('drop', function (event) { event.preventDefault(); });

    form.addEventListener('submit', function (event) {
        event.preventDefault();
        if (!selectedFile) { return; }
        showError('');
        startButton.disabled = true;
        startButton.textContent = 'Yükleniyor…';

        var data = new FormData();
        data.append('file', selectedFile);
        data.append('profile', form.elements.profile.value);
        data.append('decompiler', form.elements.decompiler.value);

        fetch('/web/jobs', { method: 'POST', body: data })
            .then(function (response) {
                return response.json().catch(function () { return {}; }).then(function (body) {
                    if (!response.ok) {
                        throw new Error(body.error || ('Sunucu hatası: HTTP ' + response.status));
                    }
                    return body;
                });
            })
            .then(function (job) {
                window.PhoenixProgress.open(job.id);
                refreshRecent();
            })
            .catch(function (error) { showError(error.message); })
            .finally(function () {
                startButton.disabled = false;
                startButton.textContent = 'Kurtarmayı Başlat →';
            });
    });

    // "Recent projects" card: reloaded from the server (a Thymeleaf fragment) when a job changes.
    function refreshRecent() {
        fetch('/web/jobs/recent', { cache: 'no-store' })
            .then(function (response) { return response.ok ? response.text() : null; })
            .then(function (html) {
                var current = document.getElementById('recent-card');
                if (!html || !current) { return; }
                var template = document.createElement('template');
                template.innerHTML = html.trim();
                var fresh = template.content.getElementById('recent-card');
                if (fresh) { current.replaceWith(fresh); }
            })
            .catch(function () { /* keep the old list */ });
    }

    document.addEventListener('click', function (event) {
        var button = event.target.closest('.open-job');
        if (button) { window.PhoenixProgress.open(button.getAttribute('data-job-id')); }
    });
    document.addEventListener('phoenix:job-finished', refreshRecent);
    document.addEventListener('phoenix:progress-closed', refreshRecent);
})();
