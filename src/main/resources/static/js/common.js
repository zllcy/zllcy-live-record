(function () {
    'use strict';

    async function api(path, options) {
        const opts = Object.assign({ headers: {} }, options || {});
        if (opts.body && typeof opts.body !== 'string') {
            opts.body = JSON.stringify(opts.body);
            opts.headers['Content-Type'] = 'application/json';
        }
        const response = await fetch(path, opts);
        const contentType = response.headers.get('content-type') || '';
        let payload = null;
        if (response.status !== 204) {
            if (contentType.includes('application/json')) {
                try {
                    payload = await response.json();
                } catch (e) {
                    payload = null;
                }
            } else {
                payload = await response.text();
            }
        }
        if (!response.ok) {
            const message = payload && typeof payload === 'object' && payload.error
                ? payload.error
                : '请求失败 (' + response.status + ')';
            throw new Error(message);
        }
        return payload;
    }

    function esc(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function spinner() {
        return '<span class="spinner" aria-hidden="true"></span>';
    }

    function pad(value) {
        return String(value).padStart(2, '0');
    }

    function fmtTime(iso) {
        if (!iso) {
            return '—';
        }
        const date = new Date(iso);
        if (Number.isNaN(date.getTime())) {
            return '—';
        }
        return date.getFullYear() + '-' + pad(date.getMonth() + 1) + '-' + pad(date.getDate())
            + ' ' + pad(date.getHours()) + ':' + pad(date.getMinutes()) + ':' + pad(date.getSeconds());
    }

    function fmtDuration(seconds) {
        if (seconds == null) {
            return '—';
        }
        const total = Math.max(0, Math.floor(Number(seconds) || 0));
        const hours = Math.floor(total / 3600);
        const minutes = Math.floor((total % 3600) / 60);
        const secs = total % 60;
        return hours > 0
            ? hours + ':' + pad(minutes) + ':' + pad(secs)
            : minutes + ':' + pad(secs);
    }

    function fmtSize(bytes) {
        const value = Number(bytes) || 0;
        if (value <= 0) {
            return '0 B';
        }
        const units = ['B', 'KB', 'MB', 'GB', 'TB'];
        let size = value;
        let index = 0;
        while (size >= 1024 && index < units.length - 1) {
            size /= 1024;
            index++;
        }
        return (index === 0 ? size.toFixed(0) : size.toFixed(1)) + ' ' + units[index];
    }

    const TOAST_META = {
        success: {
            title: '操作成功',
            icon: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" '
                + 'stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"></path></svg>'
        },
        error: {
            title: '操作失败',
            icon: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" '
                + 'stroke-linecap="round" stroke-linejoin="round"><path d="M12 7v6"></path><path d="M12 17h.01"></path></svg>'
        }
    };

    function toast(message, type, title) {
        let container = document.getElementById('toast-container');
        if (!container) {
            container = document.createElement('div');
            container.id = 'toast-container';
            container.className = 'toast-container';
            document.body.appendChild(container);
        }

        const kind = type === 'error' ? 'error' : 'success';
        const meta = TOAST_META[kind];
        const item = document.createElement('div');
        item.className = 'toast ' + kind;
        item.setAttribute('role', kind === 'error' ? 'alert' : 'status');

        const icon = document.createElement('span');
        icon.className = 'toast-icon';
        icon.setAttribute('aria-hidden', 'true');
        icon.innerHTML = meta.icon;

        const copy = document.createElement('div');
        copy.className = 'toast-copy';

        const heading = document.createElement('strong');
        heading.className = 'toast-title';
        heading.textContent = title || meta.title;

        const text = document.createElement('span');
        text.className = 'toast-message';
        text.textContent = message;

        const close = document.createElement('button');
        close.type = 'button';
        close.className = 'toast-close';
        close.setAttribute('aria-label', '关闭提示');
        close.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" '
            + 'stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18"></path></svg>';

        let timer = null;
        let removed = false;
        function dismiss() {
            if (removed) {
                return;
            }
            removed = true;
            window.clearTimeout(timer);
            item.classList.add('leaving');
            window.setTimeout(function () {
                item.remove();
            }, 200);
        }

        close.addEventListener('click', dismiss);
        item.addEventListener('mouseenter', function () {
            window.clearTimeout(timer);
        });
        item.addEventListener('mouseleave', function () {
            if (!removed) {
                timer = window.setTimeout(dismiss, 1600);
            }
        });

        copy.appendChild(heading);
        copy.appendChild(text);
        item.appendChild(icon);
        item.appendChild(copy);
        item.appendChild(close);
        container.appendChild(item);
        timer = window.setTimeout(dismiss, 4000);
    }

    let confirmState = null;

    function settleConfirm(result) {
        if (!confirmState) {
            return;
        }
        const state = confirmState;
        confirmState = null;
        state.backdrop.classList.add('hidden');
        document.body.classList.remove('modal-open');
        if (state.previousFocus && typeof state.previousFocus.focus === 'function') {
            state.previousFocus.focus();
        }
        state.resolve(result);
    }

    function confirmAction(options) {
        const opts = Object.assign({
            title: '确认操作',
            message: '',
            confirmText: '确定',
            cancelText: '取消',
            danger: true
        }, options || {});

        return new Promise(function (resolve) {
            const backdrop = document.getElementById('confirm-modal');
            if (!backdrop) {
                resolve(window.confirm(opts.message));
                return;
            }

            const title = document.getElementById('confirm-title');
            const message = document.getElementById('confirm-message');
            const icon = document.getElementById('confirm-icon');
            const cancel = document.getElementById('confirm-cancel');
            const ok = document.getElementById('confirm-ok');

            if (!backdrop.dataset.bound) {
                backdrop.dataset.bound = '1';
                cancel.addEventListener('click', function () {
                    settleConfirm(false);
                });
                ok.addEventListener('click', function () {
                    settleConfirm(true);
                });
                backdrop.addEventListener('click', function (event) {
                    if (event.target === backdrop) {
                        settleConfirm(false);
                    }
                });
                document.addEventListener('keydown', function (event) {
                    if (confirmState && event.key === 'Escape') {
                        event.preventDefault();
                        event.stopPropagation();
                        settleConfirm(false);
                    }
                }, true);
            }

            title.textContent = opts.title;
            message.textContent = opts.message;
            ok.textContent = opts.confirmText;
            cancel.textContent = opts.cancelText;
            const danger = opts.danger !== false;
            icon.classList.toggle('danger', danger);
            ok.classList.toggle('danger-solid', danger);
            ok.classList.toggle('primary', !danger);

            confirmState = {
                resolve: resolve,
                backdrop: backdrop,
                previousFocus: document.activeElement
            };
            backdrop.classList.remove('hidden');
            document.body.classList.add('modal-open');
            window.requestAnimationFrame(function () {
                cancel.focus();
            });
        });
    }

    async function refreshSystemStatus() {
        const banner = document.getElementById('ffmpeg-banner');
        const bannerTitle = document.getElementById('banner-title');
        const bannerText = document.getElementById('banner-text');
        try {
            const system = await api('/api/system');
            if (!banner) {
                return;
            }
            if (!system.ffmpegAvailable) {
                banner.classList.remove('hidden');
                bannerTitle.textContent = '未检测到 ffmpeg，录制功能不可用';
                bannerText.textContent = system.ffmpegError
                    || '请安装 ffmpeg，或通过环境变量 FFMPEG_PATH 指定可执行文件路径。';
            } else if (!system.recordDirWritable) {
                banner.classList.remove('hidden');
                bannerTitle.textContent = '录制目录不可写';
                bannerText.textContent = '请检查目录权限：' + system.recordDir;
            } else {
                banner.classList.add('hidden');
            }
        } catch (e) {
            if (banner) {
                banner.classList.remove('hidden');
                bannerTitle.textContent = '无法获取服务状态';
                bannerText.textContent = e.message || '请确认服务是否正常运行。';
            }
        }
    }

    document.addEventListener('error', function (event) {
        const target = event.target;
        if (target && target.tagName === 'IMG' && target.classList.contains('avatar-img')) {
            target.style.display = 'none';
        }
    }, true);

    window.LiveRec = {
        api: api,
        esc: esc,
        spinner: spinner,
        fmtTime: fmtTime,
        fmtDuration: fmtDuration,
        fmtSize: fmtSize,
        toast: toast,
        confirmAction: confirmAction,
        refreshSystemStatus: refreshSystemStatus
    };

    document.addEventListener('DOMContentLoaded', function () {
        refreshSystemStatus();
        window.setInterval(refreshSystemStatus, 30000);
    });
})();
