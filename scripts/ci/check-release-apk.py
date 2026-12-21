"""核对 Demo 的最终 Release APK，避免源集或清单合并把调试配置带入生产包。"""
import json
import os
from pathlib import Path
import subprocess
import zipfile


def verify(apk, aapt):
    with zipfile.ZipFile(apk) as archive:
        asset = 'assets/base_urls_config.json'
        if archive.namelist().count(asset) != 1:
            raise ValueError('Release 必须包含唯一地址配置')
        config = json.loads(archive.read(asset))
        # 只能与独立确认的业务清单对照。仅比较源码文件和 APK 无法发现源文件本身填错。
        approved = {'order': 'https://order.example.com/', 'login': 'https://login.example.com/'}
        env, = config['environments']
        rows = env['urls']
        if (config.get('defaultEnvironment') != 'production' or env['id'] != 'production'
                or sorted(env['requiredKeys']) != sorted(approved) or len(rows) != len(approved)
                or {row['configKey']: row['url'] for row in rows if row['select'] is True} != approved):
            raise ValueError('Release 业务或地址与已审核清单不一致')
        if config != json.loads(Path('app/src/release/assets/base_urls_config.json').read_text()):
            raise ValueError('Release APK 与审核过的生产资源不一致')
        if any(name.endswith('/base_urls_config_example.json') for name in archive.namelist()):
            raise ValueError('Release 不能包含旧版地址示例')
    manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True)
    if 'BaseUrlManagerActivity' in manifest or 'com.logan.multiurlmanager.App"' not in manifest:
        raise ValueError('Release 清单中存在管理页或未使用生产初始化入口')


if __name__ == '__main__':
    verify(Path('app/build/outputs/apk/release/app-release-unsigned.apk'),
           Path(os.environ['ANDROID_HOME']) / 'build-tools/36.0.0/aapt')
    print('Release 生产配置及入口校验通过')
