(function () {
    'use strict';

    const { api, spinner, toast } = window.LiveRec;

    const modal = document.getElementById('settings-modal');
    const trigger = document.getElementById('settings-btn');
    if (!modal || !trigger) {
        return;
    }

    const form = document.getElementById('settings-form');
    const submit = document.getElementById('settings-submit');
    const versionLabel = document.getElementById('settings-version');
    const outputFormat = document.getElementById('setting-output-format');
    const fileNameTemplate = document.getElementById('setting-file-name-template');
    const bilibiliCookie = document.getElementById('setting-bili-cookie');
    const douyinCookie = document.getElementById('setting-douyin-cookie');
    const douyuCookie = document.getElementById('setting-douyu-cookie');
    const huyaCookie = document.getElementById('setting-huya-cookie');
    const bilibiliHint = document.getElementById('setting-bili-hint');
    const douyinHint = document.getElementById('setting-douyin-hint');
    const douyuHint = document.getElementById('setting-douyu-hint');
    const huyaHint = document.getElementById('setting-huya-hint');

    let loading = false;

    function show() {
        modal.classList.remove('hidden');
        document.body.classList.add('modal-open');
        loadSettings();
    }

    function hide() {
        modal.classList.add('hidden');
        document.body.classList.remove('modal-open');
    }

    async function loadSettings() {
        if (loading) {
            return;
        }
        loading = true;
        try {
            const [settings, system] = await Promise.all([
                api('/api/settings'),
                // 版本信息只用于展示，获取失败不应影响设置表单
                api('/api/system').catch(function () { return null; })
            ]);
            if (system && system.version) {
                versionLabel.textContent = '版本 ' + system.version;
            }
            outputFormat.value = settings.outputFormat;
            fileNameTemplate.value = settings.fileNameTemplate || '';
            bilibiliCookie.value = settings.bilibiliCookie || '';
            douyinCookie.value = settings.douyinCookie || '';
            douyuCookie.value = settings.douyuCookie || '';
            huyaCookie.value = settings.huyaCookie || '';
            bilibiliHint.textContent = '留空时使用环境变量 BILI_COOKIE'
                + (settings.bilibiliEnvCookie ? '（已配置）' : '（未配置）')
                + '。原画 / 蓝光通常需要登录 Cookie。';
            douyinHint.textContent = settings.douyinEnvCookie
                ? '留空时使用环境变量 DOUYIN_COOKIE（已配置），否则自动获取 ttwid。'
                : '留空时自动获取 ttwid；遇到风控可填写浏览器 Cookie。';
            douyuHint.textContent = '留空时使用环境变量 DOUYU_COOKIE'
                + (settings.douyuEnvCookie ? '（已配置）' : '（未配置）')
                + '。原画被降档时可填写登录 Cookie。';
            huyaHint.textContent = '留空时使用环境变量 HUYA_COOKIE'
                + (settings.huyaEnvCookie ? '（已配置）' : '（未配置）')
                + '；虎牙通常不需要 Cookie。';
        } catch (e) {
            toast(e.message || '读取设置失败', 'error');
        } finally {
            loading = false;
        }
    }

    trigger.addEventListener('click', show);
    document.getElementById('settings-close').addEventListener('click', hide);
    document.getElementById('settings-cancel').addEventListener('click', hide);
    modal.addEventListener('click', function (event) {
        if (event.target === modal) {
            hide();
        }
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && !modal.classList.contains('hidden')) {
            hide();
        }
    });

    form.addEventListener('submit', async function (event) {
        event.preventDefault();
        submit.disabled = true;
        const originalLabel = submit.textContent;
        submit.innerHTML = spinner() + '保存中';
        try {
            await api('/api/settings', {
                method: 'PUT',
                body: {
                    outputFormat: outputFormat.value,
                    fileNameTemplate: fileNameTemplate.value,
                    bilibiliCookie: bilibiliCookie.value,
                    douyinCookie: douyinCookie.value,
                    douyuCookie: douyuCookie.value,
                    huyaCookie: huyaCookie.value
                }
            });
            toast('设置已保存，新的录制与下一次检测生效');
            hide();
        } catch (e) {
            toast(e.message || '保存设置失败', 'error');
        } finally {
            submit.disabled = false;
            submit.textContent = originalLabel;
        }
    });
})();
