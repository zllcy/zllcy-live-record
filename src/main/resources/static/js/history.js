(function () {
    'use strict';

    const { api, esc, spinner, fmtTime, fmtDuration, fmtSize, toast, confirmAction } = window.LiveRec;

    const PLATFORM_CLASSES = {
        BILIBILI: 'bili',
        DOUYIN: 'douyin',
        DOUYU: 'douyu',
        HUYA: 'huya'
    };

    const tbody = document.getElementById('file-tbody');
    const platformFilter = document.getElementById('filter-platform');
    const statusFilter = document.getElementById('filter-status');
    const keywordFilter = document.getElementById('filter-keyword');
    const countLabel = document.getElementById('file-count');
    const selectAll = document.getElementById('select-all-files');
    const batchDeleteBtn = document.getElementById('batch-delete-btn');
    const previewModal = document.getElementById('preview-modal');
    const previewTitle = document.getElementById('preview-title');
    const previewSub = document.getElementById('preview-sub');
    const previewVideo = document.getElementById('preview-video');
    const previewLoading = document.getElementById('preview-loading');
    const previewLoadingTitle = document.getElementById('preview-loading-title');
    const previewLoadingText = document.getElementById('preview-loading-text');
    const previewError = document.getElementById('preview-error');
    const previewErrorText = document.getElementById('preview-error-text');
    const previewMeta = document.getElementById('preview-meta');
    const previewDownload = document.getElementById('preview-download');
    const previewClose = document.getElementById('preview-close');

    let files = [];
    let visibleFiles = [];
    let loading = false;
    let batchDeleting = false;
    let previewController = null;
    let previewToken = 0;
    let previewFile = null;
    const deleting = new Set();
    const selected = new Set();

    function updateRecordingTimes() {
        document.querySelectorAll('[data-started-at]').forEach(function (element) {
            const startedAt = Date.parse(element.getAttribute('data-started-at'));
            if (!Number.isNaN(startedAt)) {
                element.textContent = fmtDuration(Math.max(0, Math.floor((Date.now() - startedAt) / 1000)));
            }
        });
    }

    function durationOf(file) {
        if (file.status === 'RECORDING' && file.startedAt) {
            const started = new Date(file.startedAt).getTime();
            if (!Number.isNaN(started)) {
                return Math.max(0, Math.floor((Date.now() - started) / 1000));
            }
        }
        return file.durationSeconds;
    }

    function isProcessing(file) {
        return file.status === 'PROCESSING';
    }

    function isBusy(file) {
        return file.recording || isProcessing(file);
    }

    function isSelectable(file) {
        return !isBusy(file) && !deleting.has(file.id) && !batchDeleting;
    }

    function updateSelectionControls() {
        const selectable = visibleFiles.filter(isSelectable);
        const selectedVisible = selectable.filter(function (file) {
            return selected.has(file.id);
        }).length;
        const allSelected = selectable.length > 0 && selectedVisible === selectable.length;
        selectAll.checked = allSelected;
        selectAll.indeterminate = selectedVisible > 0 && !allSelected;
        selectAll.disabled = batchDeleting || selectable.length === 0;
        batchDeleteBtn.disabled = batchDeleting || deleting.size > 0 || selected.size === 0;
        batchDeleteBtn.innerHTML = batchDeleting
            ? spinner() + '删除中'
            : '批量删除' + (selected.size ? ' (' + selected.size + ')' : '');
    }

    function isMp4File(file) {
        return /\.mp4$/i.test(file.fileName || '');
    }

    function showPreviewError(message) {
        previewLoading.classList.add('hidden');
        previewError.classList.remove('hidden');
        previewErrorText.textContent = message;
    }

    function closePreview() {
        if (previewModal.classList.contains('hidden')) {
            return;
        }
        previewToken += 1;
        previewFile = null;
        if (previewController) {
            previewController.abort();
            previewController = null;
        }
        previewVideo.pause();
        previewVideo.removeAttribute('src');
        previewVideo.load();
        previewModal.classList.add('hidden');
        document.body.classList.remove('modal-open');
    }

    async function openPreview(file) {
        if (!file || isBusy(file)) {
            const message = isProcessing(file)
                ? '文件正在转换为 MP4，请稍候再试'
                : '录制进行中，暂不能预览';
            toast(message, 'error', '暂不能预览');
            return;
        }
        if (previewController) {
            previewController.abort();
            previewController = null;
        }
        previewToken += 1;
        const token = previewToken;
        previewFile = file;

        previewTitle.textContent = file.fileName || '录制文件';
        previewSub.textContent = [file.streamerName, file.platformLabel, fmtTime(file.startedAt)]
            .filter(Boolean).join(' · ');
        previewMeta.textContent = '时长 ' + fmtDuration(durationOf(file))
            + ' · 大小 ' + fmtSize(file.fileSize);
        previewDownload.href = '/api/files/' + file.id + '/download';

        previewVideo.pause();
        previewVideo.removeAttribute('src');
        previewVideo.load();
        previewError.classList.add('hidden');
        previewLoading.classList.remove('hidden');
        const mp4 = isMp4File(file);
        previewLoadingTitle.textContent = mp4 ? '正在载入视频' : '正在准备预览';
        previewLoadingText.textContent = mp4
            ? '视频加载完成后即可播放。'
            : '首次预览 FLV / TS 文件需要转换为 MP4，请稍候…';

        previewModal.classList.remove('hidden');
        document.body.classList.add('modal-open');
        window.requestAnimationFrame(function () {
            previewClose.focus();
        });

        const controller = new AbortController();
        previewController = controller;
        try {
            const result = await api('/api/files/' + file.id + '/preview', {
                method: 'POST',
                signal: controller.signal
            });
            if (token !== previewToken) {
                return;
            }
            if (!result || !result.url) {
                throw new Error('预览地址无效');
            }
            previewVideo.src = result.url;
            previewVideo.load();
            const playing = previewVideo.play();
            if (playing && typeof playing.catch === 'function') {
                playing.catch(function () {
                    // 浏览器可能因自动播放策略拒绝，保留控制条由用户手动播放
                });
            }
        } catch (e) {
            if (token !== previewToken || (e && e.name === 'AbortError')) {
                return;
            }
            showPreviewError(e.message || '预览准备失败，请稍后重试或下载观看');
        } finally {
            if (previewController === controller) {
                previewController = null;
            }
        }
    }

    function statusBadge(file) {
        const map = {
            RECORDING: '<span class="badge recording"><span class="pulse"></span>录制中</span>',
            PROCESSING: '<span class="badge busy"><span class="spinner"></span>转换中</span>',
            COMPLETED: '<span class="badge completed">已完成</span>'
        };
        return map[file.status] || '<span class="badge unknown">' + esc(file.statusLabel) + '</span>';
    }

    function renderRow(file) {
        const platformClass = PLATFORM_CLASSES[file.platform] || 'douyin';
        const busy = deleting.has(file.id);
        const checked = selected.has(file.id);
        const selectable = isSelectable(file);
        const canDelete = selectable;
        const canPreview = !isBusy(file) && !busy && !batchDeleting;
        const durationAttr = file.status === 'RECORDING' && file.startedAt
            ? ' data-started-at="' + esc(file.startedAt) + '"'
            : '';
        return '<tr class="' + (checked ? 'selected' : '') + '">'
            + '<td class="select-cell"><input type="checkbox" class="row-select" data-id="' + esc(file.id) + '"'
            + (checked ? ' checked' : '') + (selectable ? '' : ' disabled') + ' aria-label="选择此文件"></td>'
            + '<td class="muted nowrap">' + fmtTime(file.startedAt) + '</td>'
            + '<td><div class="line1 file-streamer">'
            + '<span class="file-streamer-name" title="' + esc(file.streamerName) + '">'
            + esc(file.streamerName) + '</span>'
            + '<span class="platform-tag ' + platformClass + '">' + esc(file.platformLabel) + '</span></div>'
            + '<div class="line2 ellipsis" title="' + esc(file.folder || '录制根目录') + '">'
            + esc(file.folder || '录制根目录') + '</div></td>'
            + '<td><div class="line1 ellipsis" title="' + esc(file.fileName) + '">'
            + esc(file.fileName) + '</div>'
            + '<div class="line2 ellipsis" title="' + esc(file.relativePath) + '">'
            + esc(file.relativePath) + '</div></td>'
            + '<td class="nowrap"><span' + durationAttr + '>' + fmtDuration(durationOf(file)) + '</span></td>'
            + '<td class="nowrap">' + fmtSize(file.fileSize) + '</td>'
            + '<td>' + statusBadge(file) + '</td>'
            + '<td><div class="row-actions">'
            + '<button class="btn tiny action-preview" type="button" data-action="preview" data-id="' + esc(file.id) + '"'
            + (canPreview ? '' : ' disabled') + '>预览</button>'
            + (isBusy(file)
                ? '<button class="btn tiny action-download" type="button" disabled>下载</button>'
                : '<a class="btn tiny action-download" href="/api/files/' + encodeURIComponent(file.id) + '/download">下载</a>')
            + '<button class="btn tiny action-delete" type="button" data-action="delete" data-id="' + esc(file.id) + '"'
            + (canDelete ? '' : ' disabled') + '>'
            + (busy ? spinner() + '删除中' : '删除') + '</button>'
            + '</div></td>'
            + '</tr>';
    }

    function renderFolderRow(folder, count) {
        const label = folder ? folder.split('/').join(' / ') : '录制根目录';
        return '<tr class="folder-row"><td colspan="8">'
            + '<div class="folder-heading"><span class="folder-icon" aria-hidden="true">▸</span>'
            + '<span class="folder-path" title="' + esc(folder || '录制根目录') + '">' + esc(label) + '</span>'
            + '<span class="folder-count">' + count + ' 个文件</span></div>'
            + '</td></tr>';
    }

    function render() {
        const platform = platformFilter.value;
        const status = statusFilter.value;
        const keyword = keywordFilter.value.trim().toLowerCase();
        const filtered = files.filter(function (file) {
            if (platform && file.platform !== platform) {
                return false;
            }
            if (status && file.status !== status) {
                return false;
            }
            if (keyword) {
                const haystack = [
                    file.streamerName,
                    file.folder,
                    file.fileName,
                    file.relativePath
                ].filter(Boolean).join(' ').toLowerCase();
                if (!haystack.includes(keyword)) {
                    return false;
                }
            }
            return true;
        });

        visibleFiles = filtered;
        countLabel.textContent = files.length
            ? ('显示 ' + filtered.length + ' / ' + files.length + ' 个文件')
            : '';
        updateSelectionControls();

        if (!filtered.length) {
            tbody.innerHTML = '<tr><td colspan="8" class="empty">'
                + (files.length ? '没有符合筛选条件的文件。' : '录制目录中还没有文件。')
                + '</td></tr>';
            return;
        }

        // 按实际目录分组；文件已按开始时间倒序，最近有录制的目录会排在前面
        const groups = new Map();
        filtered.forEach(function (file) {
            const key = file.folder || '';
            if (!groups.has(key)) {
                groups.set(key, []);
            }
            groups.get(key).push(file);
        });
        const rows = [];
        groups.forEach(function (groupFiles, folder) {
            rows.push(renderFolderRow(folder, groupFiles.length));
            groupFiles.forEach(function (file) {
                rows.push(renderRow(file));
            });
        });
        tbody.innerHTML = rows.join('');
    }

    async function loadFiles(silent) {
        if (loading || batchDeleting) {
            return;
        }
        loading = true;
        try {
            files = await api('/api/files');
            const selectableIds = new Set(files.filter(function (file) {
                return !isBusy(file);
            }).map(function (file) {
                return file.id;
            }));
            selected.forEach(function (id) {
                if (!selectableIds.has(id)) {
                    selected.delete(id);
                }
            });
            render();
            document.getElementById('refresh-hint').textContent =
                '更新于 ' + new Date().toLocaleTimeString('zh-CN', { hour12: false });
        } catch (e) {
            if (!silent) {
                toast(e.message || '加载录制文件失败', 'error');
            }
            if (!files.length) {
                tbody.innerHTML = '<tr><td colspan="8" class="empty error-text">加载失败：'
                    + esc(e.message || '') + '</td></tr>';
            }
        } finally {
            loading = false;
        }
    }

    tbody.addEventListener('click', async function (event) {
        const previewButton = event.target.closest('button[data-action="preview"]');
        if (previewButton) {
            const previewId = previewButton.dataset.id;
            const file = files.find(function (item) { return item.id === previewId; });
            if (!file || batchDeleting || deleting.has(previewId)) {
                return;
            }
            openPreview(file);
            return;
        }

        const button = event.target.closest('button[data-action="delete"]');
        if (!button) {
            return;
        }
        const id = button.dataset.id;
        if (deleting.has(id)) {
            return;
        }
        const confirmed = await confirmAction({
            title: '删除录制文件',
            message: '文件会从磁盘移除，无法恢复。确定继续吗？',
            confirmText: '删除'
        });
        if (!confirmed) {
            return;
        }
        deleting.add(id);
        render();
        try {
            await api('/api/files/' + encodeURIComponent(id), { method: 'DELETE' });
            files = files.filter(function (file) { return file.id !== id; });
            selected.delete(id);
            toast('文件已删除');
        } catch (e) {
            toast(e.message || '删除失败', 'error');
        } finally {
            deleting.delete(id);
            render();
            await loadFiles(true);
        }
    });

    tbody.addEventListener('change', function (event) {
        const checkbox = event.target.closest('input.row-select');
        if (!checkbox) {
            return;
        }
        const id = checkbox.dataset.id;
        if (checkbox.checked) {
            selected.add(id);
        } else {
            selected.delete(id);
        }
        const row = checkbox.closest('tr');
        if (row) {
            row.classList.toggle('selected', checkbox.checked);
        }
        updateSelectionControls();
    });

    selectAll.addEventListener('change', function () {
        if (batchDeleting) {
            return;
        }
        const selectable = visibleFiles.filter(isSelectable);
        selectable.forEach(function (file) {
            if (selectAll.checked) {
                selected.add(file.id);
            } else {
                selected.delete(file.id);
            }
        });
        render();
    });

    batchDeleteBtn.addEventListener('click', async function () {
        if (batchDeleting || deleting.size > 0 || !selected.size) {
            return;
        }
        const targets = files.filter(function (file) {
            return selected.has(file.id) && isSelectable(file);
        });
        if (!targets.length) {
            toast('没有可删除的文件', 'error');
            return;
        }
        const confirmed = await confirmAction({
            title: '批量删除录制文件',
            message: '将删除选中的 ' + targets.length + ' 个文件，文件会从磁盘移除，无法恢复。'
                + '录制中或转换中的文件不会被删除。',
            confirmText: '删除 ' + targets.length + ' 个'
        });
        if (!confirmed) {
            return;
        }

        batchDeleting = true;
        render();
        try {
            const result = await api('/api/files/batch-delete', {
                method: 'POST',
                body: { ids: targets.map(function (file) { return file.id; }) }
            });
            const deletedIds = result && Array.isArray(result.deletedIds) ? result.deletedIds : [];
            const failures = result && Array.isArray(result.failures) ? result.failures : [];
            const deletedSet = new Set(deletedIds);
            deletedIds.forEach(function (id) {
                selected.delete(id);
            });
            files = files.filter(function (file) {
                return !deletedSet.has(file.id);
            });
            if (!deletedIds.length && failures.length) {
                toast(failures[0].message || '批量删除失败', 'error');
            } else if (failures.length) {
                toast('已删除 ' + deletedIds.length + ' 个文件，'
                    + failures.length + ' 个未能删除', 'error', '部分文件未删除');
            } else if (deletedIds.length) {
                toast('已删除 ' + deletedIds.length + ' 个文件');
            } else {
                toast('没有文件被删除', 'error');
            }
        } catch (e) {
            toast(e.message || '批量删除失败', 'error');
        } finally {
            batchDeleting = false;
            render();
            await loadFiles(true);
        }
    });

    // 元数据就绪即可操作播放器；autoplay 被浏览器拦截时也能正常收起加载层
    previewVideo.addEventListener('loadedmetadata', function () {
        if (previewFile) {
            previewLoading.classList.add('hidden');
        }
    });

    previewVideo.addEventListener('loadeddata', function () {
        if (previewFile) {
            previewLoading.classList.add('hidden');
        }
    });

    previewVideo.addEventListener('error', function () {
        if (!previewFile || previewModal.classList.contains('hidden')
            || !previewVideo.getAttribute('src')) {
            return;
        }
        const code = previewVideo.error ? previewVideo.error.code : 0;
        let message = '视频加载失败，请重试或下载后观看。';
        if (code === 4) {
            message = '浏览器无法播放该视频编码，请下载后使用本地播放器观看。';
        } else if (code === 2) {
            message = '视频读取失败，请确认服务正常运行后重试。';
        } else if (code === 3) {
            message = '视频解码失败，文件可能已损坏，请下载后尝试播放。';
        }
        showPreviewError(message);
    });

    previewClose.addEventListener('click', closePreview);
    previewModal.addEventListener('click', function (event) {
        if (event.target === previewModal) {
            closePreview();
        }
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && !previewModal.classList.contains('hidden')) {
            event.preventDefault();
            closePreview();
        }
    });

    function clearSelectionAndRender() {
        selected.clear();
        render();
    }

    platformFilter.addEventListener('change', clearSelectionAndRender);
    statusFilter.addEventListener('change', clearSelectionAndRender);
    keywordFilter.addEventListener('input', clearSelectionAndRender);
    document.getElementById('refresh-btn').addEventListener('click', async function () {
        const button = this;
        const originalLabel = button.textContent;
        button.disabled = true;
        button.innerHTML = spinner() + '刷新中';
        try {
            await loadFiles(false);
        } finally {
            button.disabled = false;
            button.textContent = originalLabel;
        }
    });

    loadFiles(false);
    window.setInterval(updateRecordingTimes, 1000);
    window.setInterval(function () {
        if (!document.hidden && !batchDeleting) {
            loadFiles(true);
        }
    }, 10000);
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) {
            loadFiles(true);
        }
    });
})();
