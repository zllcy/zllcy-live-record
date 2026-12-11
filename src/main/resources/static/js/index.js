(function () {
    'use strict';

    const { api, esc, spinner, fmtTime, fmtDuration, fmtSize, toast, confirmAction } = window.LiveRec;

    const PLATFORM_QUALITIES = {
        BILIBILI: [
            { value: '10000', label: '原画' },
            { value: '400', label: '蓝光' },
            { value: '250', label: '超清' },
            { value: '150', label: '高清' },
            { value: '80', label: '流畅' }
        ],
        DOUYIN: [
            { value: 'origin', label: '原画' },
            { value: 'hd', label: '高清' },
            { value: 'sd', label: '标清' }
        ],
        DOUYU: [
            { value: '0', label: '原画' },
            { value: '8', label: '蓝光8M' },
            { value: '4', label: '蓝光4M' },
            { value: '3', label: '超清' },
            { value: '2', label: '高清' }
        ],
        HUYA: [
            { value: '0', label: '原画' },
            { value: '-1', label: '真原画' },
            { value: '14100', label: '2K HDR' },
            { value: '14000', label: '2K' },
            { value: '4200', label: 'HDR' },
            { value: '4000', label: '蓝光4M' },
            { value: '2000', label: '超清' },
            { value: '500', label: '流畅' }
        ]
    };

    const ROOM_HOME = {
        BILIBILI: 'https://live.bilibili.com/',
        DOUYIN: 'https://live.douyin.com/',
        DOUYU: 'https://www.douyu.com/',
        HUYA: 'https://www.huya.com/'
    };

    const PLATFORM_BADGES = {
        BILIBILI: { className: 'bili', text: 'B' },
        DOUYIN: { className: 'douyin', text: '抖' },
        DOUYU: { className: 'douyu', text: '斗' },
        HUYA: { className: 'huya', text: '虎' }
    };

    const tbody = document.getElementById('task-tbody');
    const modal = document.getElementById('task-modal');
    const form = document.getElementById('task-form');
    const platformSelect = document.getElementById('task-platform');
    const roomInput = document.getElementById('task-room');
    const qualitySelect = document.getElementById('task-quality');
    const qualityHint = document.getElementById('quality-hint');

    let tasks = [];
    let editingId = null;
    let loading = false;
    let submitting = false;
    let lastLoadAt = 0;
    let fastRefreshUntil = 0;
    const pending = new Map();

    function findTask(id) {
        return tasks.find(function (item) { return item.id === id; });
    }

    function replaceTask(updated) {
        if (!updated || updated.id == null) {
            return;
        }
        const index = tasks.findIndex(function (item) { return item.id === updated.id; });
        if (index >= 0) {
            tasks[index] = updated;
        } else {
            tasks.unshift(updated);
        }
    }

    function pendingLabel(action) {
        const labels = {
            check: '检测中',
            record: '启动中',
            stop: '停止中',
            auto: '保存中',
            delete: '删除中'
        };
        return labels[action] || '处理中';
    }

    function startFastRefresh(durationMs) {
        fastRefreshUntil = Math.max(fastRefreshUntil, Date.now() + (durationMs || 8000));
    }

    function delay(ms) {
        return new Promise(function (resolve) {
            window.setTimeout(resolve, ms);
        });
    }

    function updateRecordingTimes() {
        document.querySelectorAll('[data-started-at]').forEach(function (element) {
            const startedAt = Date.parse(element.getAttribute('data-started-at'));
            if (!Number.isNaN(startedAt)) {
                element.textContent = fmtDuration(Math.max(0, Math.floor((Date.now() - startedAt) / 1000)));
            }
        });
    }

    function updateQualityOptions(platform, selected) {
        const options = PLATFORM_QUALITIES[platform] || [];
        qualitySelect.innerHTML = options.map(function (option) {
            return '<option value="' + esc(option.value) + '">' + esc(option.label) + '</option>';
        }).join('');
        if (selected && options.some(function (option) { return option.value === selected; })) {
            qualitySelect.value = selected;
        }
        const hints = {
            BILIBILI: 'B 站原画 / 蓝光通常需要在配置中提供登录 Cookie（环境变量 BILI_COOKIE）。',
            DOUYIN: '抖音原画可能需要登录 Cookie；获取不到时会自动选择较低清晰度。',
            DOUYU: '斗鱼原画可能需要登录 Cookie；实际清晰度以平台返回为准，不支持时会自动降档。',
            HUYA: '虎牙支持多档码率，获取不到指定清晰度时会回退到原画。'
        };
        qualityHint.textContent = hints[platform] || '';
    }

    function statusBadges(task) {
        const action = pending.get(task.id);
        if (action === 'record' || action === 'stop') {
            return '<span class="badge busy">' + spinner() + pendingLabel(action) + '</span>';
        }

        const badges = [];
        if (task.recording) {
            const startedAt = task.recording.startedAt || '';
            const started = Date.parse(startedAt);
            const seconds = Number.isNaN(started)
                ? task.recording.durationSeconds
                : Math.max(0, Math.floor((Date.now() - started) / 1000));
            badges.push('<span class="badge recording"><span class="pulse"></span>录制中 '
                + '<span data-started-at="' + esc(startedAt) + '">' + fmtDuration(seconds) + '</span></span>');
        } else if (!task.enabled) {
            badges.push('<span class="badge muted-badge">已禁用</span>');
        } else {
            const map = {
                LIVE: '<span class="badge live"><span class="dot"></span>直播中</span>',
                OFFLINE: '<span class="badge offline">未开播</span>',
                ROUND: '<span class="badge round">轮播中</span>',
                ERROR: '<span class="badge error">检测异常</span>',
                UNKNOWN: '<span class="badge unknown">待检测</span>'
            };
            badges.push(map[task.liveStatus] || map.UNKNOWN);
        }
        if (action) {
            badges.push('<span class="badge busy">' + spinner() + pendingLabel(action) + '</span>');
        }
        let html = badges.join(' ');
        if (task.lastError && action == null) {
            html += '<div class="row-error" title="' + esc(task.lastError) + '">' + esc(task.lastError) + '</div>';
        }
        return html;
    }

    function renderRow(task) {
        const badge = PLATFORM_BADGES[task.platform] || { className: 'douyin', text: '?' };
        const platformClass = badge.className;
        const fallback = badge.text;
        const roomUrl = (ROOM_HOME[task.platform] || '') + encodeURIComponent(task.roomId);
        const cover = task.coverUrl
            ? '<span class="avatar-fallback">' + fallback + '</span>'
                + '<img class="avatar-img" src="' + esc(task.coverUrl) + '" alt="" loading="lazy" referrerpolicy="no-referrer">'
            : '<span class="avatar-fallback">' + fallback + '</span>';

        const tag = '<span class="platform-tag ' + platformClass + '">' + esc(task.platformLabel) + '</span>';
        const manualTag = task.autoRecord ? '' : '<span class="mini-tag">手动</span>';
        const sub = '<a href="' + esc(roomUrl) + '" target="_blank" rel="noopener noreferrer">'
            + esc(task.roomId) + '</a>'
            + (task.streamerName && task.name ? ' · ' + esc(task.streamerName) : '');
        const subText = task.roomId + (task.streamerName && task.name ? ' · ' + task.streamerName : '');
        const title = task.title
            ? '<span class="room-title" title="' + esc(task.title) + '">' + esc(task.title) + '</span>'
            : '';
        const remark = task.remark
            ? '<span class="remark" title="' + esc(task.remark) + '">' + esc(task.remark) + '</span>'
            : '';

        const action = pending.get(task.id);
        const busy = !!action;
        const actions = [];

        actions.push('<button class="btn tiny action-check" type="button" data-action="check" data-id="' + task.id + '"'
            + (busy ? ' disabled' : '') + '>'
            + (action === 'check' ? spinner() + '检测中' : '检测') + '</button>');
        if (task.recording || action === 'stop') {
            actions.push('<button class="btn tiny action-stop" type="button" data-action="stop" data-id="' + task.id + '"'
                + (busy ? ' disabled' : '') + '>'
                + (action === 'stop' ? spinner() + '停止中' : '停止') + '</button>');
        } else {
            actions.push('<button class="btn tiny action-record" type="button" data-action="record" data-id="'
                + task.id + '"' + (task.enabled && !busy ? '' : ' disabled') + '>'
                + (action === 'record' ? spinner() + '启动中' : '录制') + '</button>');
        }
        actions.push('<button class="btn tiny action-edit" type="button" data-action="edit" data-id="' + task.id + '"'
            + (busy ? ' disabled' : '') + '>编辑</button>');
        actions.push('<button class="btn tiny action-delete" type="button" data-action="delete" data-id="'
            + task.id + '"' + (busy ? ' disabled' : '') + '>'
            + (action === 'delete' ? spinner() + '删除中' : '删除') + '</button>');

        return '<tr class="' + (task.enabled ? '' : 'row-disabled') + '">'
            + '<td><div class="room-cell">'
            + '<div class="avatar">' + cover + '</div>'
            + '<div class="room-main">'
            + '<div class="room-name"><span class="room-display-name" title="' + esc(task.displayName) + '">'
            + esc(task.displayName) + '</span>' + tag + manualTag + '</div>'
            + '<div class="room-sub" title="' + esc(subText) + '">' + sub + '</div>'
            + title + remark
            + '</div></div></td>'
            + '<td>' + statusBadges(task) + '</td>'
            + '<td><span class="quality">' + esc(task.qualityLabel) + '</span></td>'
            + '<td><label class="switch"><input type="checkbox" data-action="auto-record" data-id="' + task.id + '"'
            + (task.autoRecord ? ' checked' : '') + (task.enabled && !busy ? '' : ' disabled')
            + '><span class="slider"></span></label></td>'
            + '<td class="muted nowrap">' + fmtTime(task.lastCheckedAt) + '</td>'
            + '<td><div class="row-actions">' + actions.join('') + '</div></td>'
            + '</tr>';
    }

    function render() {
        const total = tasks.length;
        const live = tasks.filter(function (task) { return task.liveStatus === 'LIVE'; }).length;
        const recording = tasks.filter(function (task) { return !!task.recording; }).length;
        document.getElementById('stat-total').textContent = total;
        document.getElementById('stat-live').textContent = live;
        document.getElementById('stat-recording').textContent = recording;

        if (!tasks.length) {
            tbody.innerHTML = '<tr><td colspan="6" class="empty">还没有监控任务，点击右上角「添加任务」开始。</td></tr>';
            return;
        }
        tbody.innerHTML = tasks.map(renderRow).join('');
    }

    async function loadTasks(silent) {
        if (loading) {
            return;
        }
        loading = true;
        lastLoadAt = Date.now();
        try {
            const previous = tasks;
            tasks = (await api('/api/tasks')).map(function (task) {
                // 开关保存期间保留前端的乐观状态，避免轮询把开关拨回去
                if (pending.get(task.id) === 'auto') {
                    const local = previous.find(function (item) { return item.id === task.id; });
                    if (local) {
                        task.autoRecord = local.autoRecord;
                    }
                }
                return task;
            });
            render();
            updateRecordingTimes();
            document.getElementById('refresh-hint').textContent =
                '更新于 ' + new Date().toLocaleTimeString('zh-CN', { hour12: false });
        } catch (e) {
            if (!silent) {
                toast(e.message || '加载任务失败', 'error');
            }
            if (!tasks.length) {
                tbody.innerHTML = '<tr><td colspan="6" class="empty error-text">加载失败：'
                    + esc(e.message || '') + '</td></tr>';
            }
        } finally {
            loading = false;
        }
    }

    function openModal(task) {
        submitting = false;
        document.getElementById('modal-close').disabled = false;
        document.getElementById('modal-cancel').disabled = false;
        editingId = task ? task.id : null;
        document.getElementById('modal-title').textContent = task ? '编辑任务' : '添加任务';
        document.getElementById('task-submit').textContent = task ? '保存' : '添加';
        platformSelect.disabled = !!task;
        roomInput.disabled = !!task;
        platformSelect.value = task ? task.platform : 'BILIBILI';
        roomInput.value = task ? task.roomId : '';
        updateQualityOptions(platformSelect.value, task ? task.quality : null);
        document.getElementById('task-auto').checked = task ? task.autoRecord : true;
        document.getElementById('task-enabled').checked = task ? task.enabled : true;
        document.getElementById('task-name').value = task && task.name ? task.name : '';
        document.getElementById('task-remark').value = task && task.remark ? task.remark : '';
        modal.classList.remove('hidden');
        document.body.classList.add('modal-open');
        if (!task) {
            window.setTimeout(function () { roomInput.focus(); }, 30);
        }
    }

    function closeModal() {
        modal.classList.add('hidden');
        document.body.classList.remove('modal-open');
        editingId = null;
    }

    async function waitForRecordingEnd(taskId, timeoutMs) {
        const deadline = Date.now() + timeoutMs;
        await delay(700);
        while (Date.now() < deadline) {
            await loadTasks(true);
            const current = findTask(taskId);
            if (!current || !current.recording) {
                return;
            }
            await delay(800);
        }
    }

    async function performTaskAction(task, action, request, successMessage) {
        if (pending.has(task.id)) {
            return;
        }
        pending.set(task.id, action);
        render();
        try {
            const updated = await request();
            if (updated && updated.id != null) {
                replaceTask(updated);
            }
            if (successMessage) {
                toast(successMessage);
            }
            startFastRefresh(10000);
            if (action === 'stop') {
                // 停止接口只负责通知 ffmpeg；等待列表里真的不再显示录制中
                await waitForRecordingEnd(task.id, 12000);
            }
        } catch (e) {
            toast(e.message || '操作失败', 'error');
        } finally {
            pending.delete(task.id);
            render();
            await loadTasks(true);
        }
    }

    tbody.addEventListener('click', async function (event) {
        const button = event.target.closest('button[data-action]');
        if (!button) {
            return;
        }
        const id = Number(button.dataset.id);
        const action = button.dataset.action;
        const task = findTask(id);
        if (!task || pending.has(id)) {
            return;
        }

        if (action === 'edit') {
            openModal(task);
            return;
        }
        if (action === 'delete') {
            const confirmed = await confirmAction({
                title: '删除任务',
                message: '确定删除任务「' + task.displayName + '」吗？\n已录制的文件不会被删除。',
                confirmText: '删除'
            });
            if (!confirmed) {
                return;
            }
            pending.set(id, 'delete');
            render();
            try {
                await api('/api/tasks/' + id, { method: 'DELETE' });
                tasks = tasks.filter(function (item) { return item.id !== id; });
                toast('任务已删除');
                startFastRefresh(4000);
            } catch (e) {
                toast(e.message || '操作失败', 'error');
            } finally {
                pending.delete(id);
                render();
                await loadTasks(true);
            }
            return;
        }
        if (action === 'check') {
            await performTaskAction(task, 'check', function () {
                return api('/api/tasks/' + id + '/check', { method: 'POST' });
            }, '检测完成');
            return;
        }
        if (action === 'record') {
            await performTaskAction(task, 'record', function () {
                return api('/api/tasks/' + id + '/record', { method: 'POST' });
            }, '已开始录制');
            return;
        }
        if (action === 'stop') {
            const confirmed = await confirmAction({
                title: '停止录制',
                message: '确定停止当前录制吗？停止后会同时关闭该任务的自动录制，已录制的文件会保留。',
                confirmText: '停止录制',
                danger: false
            });
            if (!confirmed) {
                return;
            }
            await performTaskAction(task, 'stop', function () {
                return api('/api/tasks/' + id + '/stop', { method: 'POST' });
            }, '已停止录制，自动录制已关闭');
            return;
        }
    });

    tbody.addEventListener('change', async function (event) {
        const input = event.target.closest('input[data-action="auto-record"]');
        if (!input) {
            return;
        }
        const id = Number(input.dataset.id);
        const task = findTask(id);
        if (!task || pending.has(id)) {
            return;
        }
        const enabled = input.checked;
        const previous = task.autoRecord;
        // 先切换本地状态，请求失败时再回滚
        task.autoRecord = enabled;
        pending.set(id, 'auto');
        render();
        try {
            const updated = await api('/api/tasks/' + id, {
                method: 'PUT',
                body: { autoRecord: enabled }
            });
            replaceTask(updated);
            toast(enabled ? '已开启自动录制' : '已关闭自动录制');
            startFastRefresh(5000);
        } catch (e) {
            const current = findTask(id);
            if (current) {
                current.autoRecord = previous;
            }
            toast(e.message || '更新失败', 'error');
        } finally {
            pending.delete(id);
            render();
            await loadTasks(true);
        }
    });

    platformSelect.addEventListener('change', function () {
        updateQualityOptions(platformSelect.value, null);
    });

    document.getElementById('add-task-btn').addEventListener('click', function () {
        openModal(null);
    });

    document.getElementById('refresh-btn').addEventListener('click', async function () {
        const button = this;
        const originalLabel = button.textContent;
        button.disabled = true;
        button.innerHTML = spinner() + '刷新中';
        try {
            await loadTasks(false);
        } finally {
            button.disabled = false;
            button.textContent = originalLabel;
        }
    });

    document.getElementById('modal-close').addEventListener('click', function () {
        if (!submitting) {
            closeModal();
        }
    });
    document.getElementById('modal-cancel').addEventListener('click', function () {
        if (!submitting) {
            closeModal();
        }
    });
    modal.addEventListener('click', function (event) {
        if (event.target === modal && !submitting) {
            closeModal();
        }
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && !submitting && !modal.classList.contains('hidden')) {
            closeModal();
        }
    });

    form.addEventListener('submit', async function (event) {
        event.preventDefault();
        if (submitting) {
            return;
        }
        const button = document.getElementById('task-submit');
        const platform = platformSelect.value;
        const room = roomInput.value.trim();
        const payload = {
            platform: platform,
            room: room,
            quality: qualitySelect.value,
            autoRecord: document.getElementById('task-auto').checked,
            enabled: document.getElementById('task-enabled').checked,
            name: document.getElementById('task-name').value.trim(),
            remark: document.getElementById('task-remark').value.trim()
        };
        if (!editingId && !room) {
            toast('请填写直播间链接或房间号', 'error', '请完善信息');
            return;
        }
        button.disabled = true;
        submitting = true;
        const closeButton = document.getElementById('modal-close');
        const cancelButton = document.getElementById('modal-cancel');
        closeButton.disabled = true;
        cancelButton.disabled = true;
        const originalLabel = button.textContent;
        const addingLabel = payload.autoRecord && payload.enabled ? '启动中' : '添加中';
        button.innerHTML = spinner() + (editingId ? '保存中' : addingLabel);
        let saved = false;
        try {
            if (editingId) {
                await api('/api/tasks/' + editingId, {
                    method: 'PUT',
                    body: {
                        quality: payload.quality,
                        autoRecord: payload.autoRecord,
                        enabled: payload.enabled,
                        name: payload.name,
                        remark: payload.remark
                    }
                });
                toast('任务已更新');
            } else {
                const created = await api('/api/tasks', { method: 'POST', body: payload });
                if (created && created.recording) {
                    toast('已添加并开始录制');
                } else if (created && created.lastError) {
                    toast('任务已添加，但首次检测异常', 'error', '首次检测异常');
                } else {
                    toast('任务已添加');
                }
            }
            saved = true;
        } catch (e) {
            toast(e.message || '保存失败', 'error');
        } finally {
            // 请求期间锁住弹窗，避免用户提前关闭后任务仍在后台创建
            submitting = false;
            closeButton.disabled = false;
            cancelButton.disabled = false;
            button.disabled = false;
            button.textContent = originalLabel;
            if (saved) {
                closeModal();
            }
        }
        await loadTasks(true);
    });

    updateQualityOptions('BILIBILI', null);
    loadTasks(false);

    async function pollTasks() {
        if (document.hidden) {
            return;
        }
        // 平时 5 秒同步一次；操作后 10 秒内加快到 1 秒，让状态变化立刻可见
        const interval = Date.now() < fastRefreshUntil ? 1000 : 5000;
        if (Date.now() - lastLoadAt >= interval) {
            await loadTasks(true);
        }
    }

    window.setInterval(pollTasks, 1000);
    window.setInterval(updateRecordingTimes, 1000);
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) {
            loadTasks(true);
        }
    });
})();
