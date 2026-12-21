"""校验实际安装包。Demo 可切换但不可调试，Release 始终锁定生产。"""
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile


def check_identity(badging, properties, debug):
    # Gradle 配置和输出文件名都不能证明安装到设备的包身份正确。
    package = next((line for line in badging.splitlines() if line.startswith('package: ')), '')
    fields = dict(re.findall(r"(\w+)='([^']*)'", package))
    for field, key in [('name', 'APP_ID'), ('versionName', 'APP_VERSION_NAME'), ('versionCode', 'APP_VERSION_CODE')]:
        if fields.get(field) != properties[key]:
            raise ValueError(f'Demo APK {field} 与 {key} 不一致')
    if ('application-debuggable' in badging.splitlines()) != debug:
        raise ValueError('Demo APK 调试标记与构建变体不一致')


def check_debug_config(config):
    environments = config['environments']
    ids = sorted(env['id'] for env in environments)
    if config['defaultEnvironment'] != 'dev' or ids != ['dev', 'production', 'test']:
        raise ValueError('Debug 默认环境或环境列表与 Demo 体验步骤不一致')
    dev = next(env for env in environments if env['id'] == 'dev')
    if not any(row['configKey'] == 'order' and row['url'] == 'https://order-backup.dev.example.com/'
               and row['select'] is False for row in dev['urls']):
        raise ValueError('Debug 缺少 README 演示所需的未选中订单备用地址')


def check_release_config(config):
    # 只能与独立确认的业务清单对照。仅比较源码文件和 APK 无法发现源文件本身填错。
    approved = {'order': 'https://order.example.com/', 'login': 'https://login.example.com/'}
    env, = config['environments']
    rows = env['urls']
    if (config.get('defaultEnvironment') != 'production' or env['id'] != 'production'
            or sorted(env['requiredKeys']) != sorted(approved) or len(rows) != len(approved)
            or {row['configKey']: row['url'] for row in rows if row['select'] is True} != approved):
        raise ValueError('Release 业务或地址与已审核清单不一致')


def verify_demo(apk, aapt, properties, *, variant):
    if variant not in ('debug', 'demo', 'release'):
        raise ValueError('未知构建变体')
    switchable = variant != 'release'
    if variant == 'demo':
        properties = dict(properties, APP_ID=properties['APP_ID'] + '.demo')
    badging = subprocess.check_output([str(aapt), 'dump', 'badging', str(apk)], text=True)
    check_identity(badging, properties, variant == 'debug')
    with zipfile.ZipFile(apk) as archive:
        asset = 'assets/base_urls_config.json'
        if archive.namelist().count(asset) != 1:
            raise ValueError(f'{variant} 必须包含唯一地址配置')
        config = json.loads(archive.read(asset))
        source = 'debug' if switchable else 'release'
        if config != json.loads((Path('app/src') / source / asset).read_text()):
            raise ValueError(f'{variant} APK 与对应源集的配置不一致')
        if any(name.endswith('/base_urls_config_example.json') for name in archive.namelist()):
            raise ValueError(f'{variant} 不能包含旧版地址示例')
    manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True)
    if 'com.logan.multiurlmanager.App"' not in manifest:
        raise ValueError(f'{variant} 未使用 Demo 初始化入口')
    if switchable:
        if 'com.logan.multiurlmanager.library.BaseUrlManagerActivity"' not in manifest:
            raise ValueError(f'{variant} 缺少管理页入口')
        check_debug_config(config)
    else:
        if 'BaseUrlManagerActivity' in manifest:
            raise ValueError('Release 清单中存在管理页')
        check_release_config(config)


if __name__ == '__main__':
    properties = dict(line.split('=', 1) for line in Path('gradle.properties').read_text().splitlines()
                      if line.startswith('APP_') and '=' in line)
    aapt = Path(os.environ['ANDROID_HOME']) / 'build-tools/36.0.0/aapt'
    root = Path('app/build/outputs/apk')
    verify_demo(root / 'release/app-release-unsigned.apk', aapt, properties, variant='release')
    verify_demo(root / 'debug/app-debug.apk', aapt, properties, variant='debug')
    verify_demo(root / 'demo/app-demo-unsigned.apk', aapt, properties, variant='demo')
    print('Debug、Demo 和 Release 版本、配置及入口校验通过')
