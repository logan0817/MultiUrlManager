#!/usr/bin/env python3
"""校验文档链接、图片、围栏示例及本地配置；不访问外部站点。"""
import json
from pathlib import Path
import re
import unicodedata
from urllib.parse import unquote
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def heading_ids(text):
    """项目使用 ATX 标题。忽略示例里的注释，按 GitHub 的常用规则处理标题和重名。"""
    result = set()
    in_code = False
    for line in text.splitlines():
        if line.startswith('```'):
            in_code = not in_code
        match = re.match(r'^#{1,6} +(.+)$', line)
        if in_code or not match:
            continue
        title = match[1].strip().lower()
        slug = ''.join(ch for ch in title if ch in '-_ ' or unicodedata.category(ch)[0] in 'LNM').replace(' ', '-')
        name = slug
        suffix = 0
        while name in result:
            suffix += 1
            name = f'{slug}-{suffix}'
        result.add(name)
    return result


def check_markdown(path):
    text = path.read_text(encoding='utf-8')
    failures = []
    if not text.endswith('\n'):
        failures.append(f'{path}: 缺少末尾换行')
    if len(re.findall(r'^```', text, re.M)) % 2:
        failures.append(f'{path}: 代码围栏未闭合')
    targets = re.findall(r'!?\[[^\]]*\]\(([^\s)]+)(?:\s+"[^"]*")?\)', text)
    targets += re.findall(r'<(?:img|a)\b[^>]*\b(?:src|href)=["\']([^"\']+)["\']', text)
    for target in targets:
        if re.match(r'^[a-zA-Z][a-zA-Z0-9+.-]*:', target):
            continue
        file, _, fragment = target.partition('#')
        destination = path.parent / unquote(file) if file else path
        if not destination.exists():
            failures.append(f'{path}: 无效本地链接或图片 {target}')
        elif fragment and destination.suffix == '.md':
            document = text if destination == path else destination.read_text(encoding='utf-8')
            if unquote(fragment) not in heading_ids(document):
                failures.append(f'{path}: 找不到目标章节 {target}')
    for language, source in re.findall(r'^```(json|xml)\s*\n(.*?)^```\s*$', text, re.M | re.S):
        try:
            if language == 'json':
                json.loads(source)
            else:
                ET.fromstring(source)
        except (ValueError, ET.ParseError) as error:
            failures.append(f'{path}: {language} 示例无法解析: {error}')
    return failures


def main():
    paths = [*ROOT.glob('*.md'), *ROOT.joinpath('docs').rglob('*.md')]
    failures = [error for path in paths for error in check_markdown(path)]
    for path in [*ROOT.glob('*/src/*/assets/*.json'), *ROOT.joinpath('docs').rglob('*.json')]:
        try:
            json.loads(path.read_text(encoding='utf-8'))
        except (ValueError, UnicodeError) as error:
            failures.append(f'{path}: {error}')
    api_source = ROOT / 'library-android/src/main/java/com/logan/multiurlmanager/library'
    sources = (api_source / 'BaseUrlManager.kt').read_text() + (api_source / 'UrlEnvironment.kt').read_text()
    for symbol in ('setDefaultEnvironment', 'snapshot', 'effectiveUrls', 'saveAsync', 'addListener', 'removeListener'):
        if f'fun {symbol}(' not in sources:
            failures.append(f'文档引用了不存在的 API: {symbol}')
    if 'class BaseUrlManagerContract ' not in (ROOT / 'library-ui/src/main/java/com/logan/multiurlmanager/library/BaseUrlManagerContract.kt').read_text():
        failures.append('文档引用的 Activity Result Contract 不存在')
    properties = dict(line.split('=', 1) for line in (ROOT / 'gradle.properties').read_text().splitlines()
                      if '=' in line and not line.startswith('#'))
    # 稳定版指南保留历史坐标，当前入口和两个可选模块必须使用同一开发版本。
    for name, artifact in [
        (name, artifact) for name in ('README.md', 'README_EN.md')
        for artifact in ('multiurlmanager', 'multiurlmanager-ui', 'multiurlmanager-okhttp')
    ] + [
        ('docs/editor.md', 'multiurlmanager-ui'), ('docs/routing.md', 'multiurlmanager-okhttp'),
    ]:
        versions = re.findall(rf'io\.github\.logan0817:{artifact}:([\w.-]+)', (ROOT / name).read_text())
        if set(versions) != {properties['APP_VERSION_NAME']}:
            failures.append(f'{name}: 缺少 {artifact} 或依赖版本与源码不一致')
    if failures:
        raise SystemExit('\n'.join(failures))
    print(f'{len(paths)} 份文档、章节链接、图片、依赖版本、JSON/XML 示例及本地 JSON 校验通过')


if __name__ == '__main__':
    main()
