// Live progress window: follows one job over Server-Sent Events (GET /web/jobs/{id}/events).
// Every text that comes from the server is set with textContent, never as HTML.
(function () {
    'use strict';

    var MAX_CONSOLE_LINES = 5000;
    var STATUS_ICONS = { PENDING: '○', RUNNING: '◌', DONE: '✓', FAILED: '✕', SKIPPED: '–' };
    var JOB_STATUS_TEXT = {
        QUEUED: 'Sırada bekliyor…',
        RUNNING: 'Çalışıyor…',
        SUCCEEDED: 'Tamamlandı',
        FAILED: 'Hata ile bitti'
    };

    var modal = document.getElementById('progress-modal');
    if (!modal) { return; }
    var windowEl = modal.querySelector('.progress-window');
    var el = {
        file: document.getElementById('pw-file'),
        archive: document.getElementById('pw-archive'),
        classes: document.getElementById('pw-classes'),
        loader: document.getElementById('pw-loader'),
        timer: document.getElementById('pw-timer'),
        stages: document.getElementById('pw-stages'),
        console: document.getElementById('pw-console'),
        status: document.getElementById('pw-status'),
        maximize: document.getElementById('pw-maximize'),
        close: document.getElementById('pw-close'),
        studio: document.getElementById('pw-studio')
    };

    var source = null;
    var timer = { baseMillis: 0, baseAt: 0, running: false, handle: null };

    function formatElapsed(millis) {
        var totalTenths = Math.floor(millis / 100);
        var minutes = Math.floor(totalTenths / 600);
        var seconds = Math.floor((totalTenths % 600) / 10);
        var tenths = totalTenths % 10;
        return String(minutes).padStart(2, '0') + ':' + String(seconds).padStart(2, '0') + '.' + tenths;
    }

    function setTimer(elapsedMillis, running) {
        timer.baseMillis = elapsedMillis;
        timer.baseAt = performance.now();
        timer.running = running;
        el.timer.textContent = formatElapsed(elapsedMillis);
        if (running && !timer.handle) {
            timer.handle = setInterval(function () {
                if (timer.running) {
                    el.timer.textContent = formatElapsed(timer.baseMillis + performance.now() - timer.baseAt);
                }
            }, 100);
        }
        if (!running && timer.handle) {
            clearInterval(timer.handle);
            timer.handle = null;
        }
    }

    function renderArchive(archive) {
        el.archive.textContent = archive ? archive.archiveType : '…';
        el.classes.textContent = archive ? archive.applicationClasses + ' sınıf' : '…';
        el.loader.textContent = archive ? String(archive.loaderClasses) : '…';
    }

    function renderStage(stage) {
        var item = el.stages.querySelector('[data-stage="' + stage.key + '"]');
        if (!item) {
            item = document.createElement('li');
            item.setAttribute('data-stage', stage.key);
            var icon = document.createElement('span');
            icon.className = 'stage-icon';
            var label = document.createElement('span');
            label.className = 'stage-label';
            var detail = document.createElement('span');
            detail.className = 'stage-detail muted small';
            item.append(icon, label, detail);
            el.stages.appendChild(item);
        }
        item.className = 'pw-stage stage-' + stage.status.toLowerCase();
        item.querySelector('.stage-icon').textContent = STATUS_ICONS[stage.status] || '○';
        item.querySelector('.stage-label').textContent = stage.label;
        item.querySelector('.stage-detail').textContent = stage.detail || '';
    }

    function lineClass(line) {
        if (line.indexOf('[ERROR]') === 0 || line.indexOf('[phoenix] HATA') === 0) { return 'line-error'; }
        if (line.indexOf('[WARNING]') === 0) { return 'line-warn'; }
        if (line.indexOf('[phoenix]') === 0) { return 'line-phoenix'; }
        if (line.indexOf('$ ') === 0) { return 'line-command'; }
        if (/Download(ing|ed) from/.test(line)) { return 'line-download'; }
        if (line.indexOf('BUILD SUCCESS') !== -1) { return 'line-ok'; }
        if (line.indexOf('BUILD FAILURE') !== -1) { return 'line-error'; }
        return '';
    }

    function appendLines(lines) {
        var stickToBottom = el.console.scrollHeight - el.console.scrollTop - el.console.clientHeight < 40;
        var fragment = document.createDocumentFragment();
        lines.forEach(function (line) {
            var span = document.createElement('span');
            span.className = lineClass(line);
            span.textContent = line + '\n';
            fragment.appendChild(span);
        });
        el.console.appendChild(fragment);
        while (el.console.childNodes.length > MAX_CONSOLE_LINES) {
            el.console.removeChild(el.console.firstChild);
        }
        if (stickToBottom) {
            el.console.scrollTop = el.console.scrollHeight;
        }
    }

    function renderStatus(view) {
        var text = JOB_STATUS_TEXT[view.status] || view.status;
        if (view.status === 'SUCCEEDED' && view.result) {
            text += ' · ' + view.result.compiledClasses + '/' + view.result.totalClasses
                + ' sınıf derlendi (%' + view.result.successRate + ')';
        }
        if (view.status === 'FAILED' && view.errorMessage) {
            text += ': ' + view.errorMessage;
        }
        var statusClass = view.status.toLowerCase();
        if (view.status === 'SUCCEEDED' && view.result && view.result.buildStatus !== 'SUCCESS') {
            // The project was generated, but Maven could not compile all of it.
            text += ' · Maven: ' + view.result.buildStatus;
            statusClass = 'warn';
        }
        el.status.textContent = text;
        el.status.className = 'small status-' + statusClass;
        if (view.status === 'SUCCEEDED') {
            el.studio.href = '/studio/' + encodeURIComponent(view.id);
            el.studio.hidden = false;
        } else {
            el.studio.hidden = true;
        }
        setTimer(view.elapsedMillis, view.status === 'RUNNING');
    }

    function renderSnapshot(view) {
        el.file.textContent = view.fileName + ' · ' + view.decompiler + ' · SHA-256 ' + view.sha256.slice(0, 12) + '…';
        el.stages.textContent = '';
        view.stages.forEach(renderStage);
        renderArchive(view.archive);
        el.console.textContent = '';
        if (view.droppedLogLines > 0) {
            appendLines(['[phoenix] İlk ' + view.droppedLogLines + ' satır yer kalmadığı için gösterilmiyor']);
        }
        appendLines(view.logs);
        renderStatus(view);
    }

    function closeSource() {
        if (source) {
            source.close();
            source = null;
        }
    }

    function parse(event) {
        return JSON.parse(event.data);
    }

    function open(jobId) {
        closeSource();
        el.file.textContent = '';
        el.stages.textContent = '';
        el.console.textContent = '';
        el.status.textContent = 'Bağlanıyor…';
        el.status.className = 'small';
        el.studio.hidden = true;
        renderArchive(null);
        setTimer(0, false);
        modal.hidden = false;
        document.body.classList.add('modal-open');
        el.close.focus();

        source = new EventSource('/web/jobs/' + encodeURIComponent(jobId) + '/events');
        source.addEventListener('snapshot', function (event) { renderSnapshot(parse(event)); });
        source.addEventListener('status', function (event) { renderStatus(parse(event)); });
        source.addEventListener('archive', function (event) { renderArchive(parse(event)); });
        source.addEventListener('stage', function (event) { renderStage(parse(event)); });
        source.addEventListener('log', function (event) { appendLines([event.data]); });
        source.addEventListener('finished', function (event) {
            var view = parse(event);
            view.stages.forEach(renderStage);
            renderStatus(view);
            closeSource();
            document.dispatchEvent(new CustomEvent('phoenix:job-finished', { detail: { id: view.id } }));
        });
        source.onerror = function () {
            // A finished job closes the stream right after its snapshot; that is not an error.
            if (source && source.readyState === EventSource.CLOSED) {
                closeSource();
            }
        };
    }

    function close() {
        closeSource();
        setTimer(timer.baseMillis, false);
        modal.hidden = true;
        document.body.classList.remove('modal-open');
        document.dispatchEvent(new CustomEvent('phoenix:progress-closed'));
    }

    el.close.addEventListener('click', close);
    el.maximize.addEventListener('click', function () {
        var maximized = windowEl.classList.toggle('maximized');
        el.maximize.setAttribute('aria-pressed', maximized ? 'true' : 'false');
        el.maximize.textContent = maximized ? '⤡' : '⤢';
        el.maximize.title = maximized ? 'Küçült' : 'Tam ekran';
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && !modal.hidden) { close(); }
    });

    window.PhoenixProgress = { open: open, close: close };
})();
