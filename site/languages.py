"""Build all public languages from the same release assets, before Pages can deploy."""
import html
import json
import re
import shutil

LANGUAGES = {
    'zh-CN': '简体中文', 'zh-TW': '繁體中文', 'en': 'English', 'ja': '日本語',
    'ko': '한국어', 'fr': 'Français', 'de': 'Deutsch', 'ru': 'Русский',
}
FILM = 'Seesea-0.80'
TAG = 'v0.80-1722'
MESSAGES = ('copied', 'copyFail', 'copy', 'fast', 'fastAPK', 'speed')


def suffix(lang):
    return '' if lang == 'zh-CN' else '.' + lang


def filename(page, lang):
    return page + suffix(lang) + '.html'


def catalog(root):
    strings = {lang: json.loads((root/'locales'/f'{lang}.json').read_text(encoding='utf8'))
               for lang in LANGUAGES}
    common = set(strings['zh-CN'])
    for lang, data in strings.items():
        if not common.issubset(data) or any(not s.strip() for s in data.values()):
            raise ValueError('Missing translation in ' + lang)
        if lang != 'zh-CN':
            if data.keys() != strings['en'].keys():
                raise ValueError('Translation keys differ in ' + lang)
            for key, value in data.items():
                if re.findall(r'@@\w+@@', value) != re.findall(r'@@\w+@@', strings['en'][key]):
                    raise ValueError(f'Download placeholder differs in {lang}/{key}')
    return strings


def menu(page, selected, label):
    other = []
    links = []
    for lang, name in LANGUAGES.items():
        href = filename(page, lang)
        other.append(f'<link rel="alternate" hreflang="{lang}" href="{href}">')
        active = ' aria-current="page"' if lang == selected else ''
        links.append(f'<a href="{href}" lang="{lang}" hreflang="{lang}"{active}>{name}</a>')
    globe = ('<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" '
             'fill="none" stroke="currentColor" stroke-width="1.6"><circle cx="12" cy="12" r="9.5"/>'
             '<ellipse cx="12" cy="12" rx="4.2" ry="9.5"/><path d="M2.5 12h19"/></svg>')
    return ''.join(other), (
        f'<details class="languages"><summary aria-label="{html.escape(label)} · {LANGUAGES[selected]}">'
        f'{globe}{LANGUAGES[selected]}</summary><div>{"".join(links)}</div></details>')


def render_pages(root, out, translations, context, files):
    times = None
    for lang, strings in translations.items():
        labels = context[lang]
        if labels['version'] != TAG:
            raise ValueError('Update localized release notes before switching to ' + labels['version'])
        ext = suffix(lang)
        readme = 'README' + ext + '.md'
        movie = FILM + ext + '.mp4'
        poster = 'film-poster' + ext + '.jpg'
        vtt = FILM + (ext or '.zh') + '.vtt'
        for name in [movie, poster, vtt]:
            path = root / name
            if not path.is_file() or not path.stat().st_size:
                raise ValueError('Missing localized media ' + name)
            shutil.copyfile(path, out / name)
        text = (root/vtt).read_text(encoding='utf8')
        cues = re.findall(r'^([\d:.]+ --> [\d:.]+)\s*$', text, re.M)
        if not text.startswith('WEBVTT') or not cues or (times and cues != times):
            raise ValueError('Subtitle timeline differs in ' + vtt)
        times = cues
        md = (root.parent/readme).read_text(encoding='utf8')
        required = [TAG, movie, files['apk']['url'], files['exe']['url']]
        required += ['(README' + suffix(item) + '.md)' for item in LANGUAGES if item != lang]
        for item in required:
            if item not in md:
                raise ValueError(f'Missing {item} in {readme}')
        # README byte counts use language-specific thousands separators.
        numbers = {re.sub(r'\D', '', n) for n in re.findall(
            r'(?<!\d)\d{1,3}(?:[., \u00a0\u202f]\d{3})+(?!\d)', md)}
        for key in ('apk', 'exe'):
            if str(files[key]['size']) not in numbers:
                raise ValueError(f'Stale download size for {key} in {readme}')
        labels.update(lang=lang, home=filename('index',lang), support=filename('support',lang),
                      readme=readme, movie=movie+'?v='+TAG, poster=poster+'?v='+TAG)
        labels['messages'] = ' '.join(
            'data-' + re.sub(r'([A-Z]+)',lambda m:'-'+m[1].lower(),k) + '="' + html.escape(strings[k]) + '"'
            for k in MESSAGES).replace('data-copy=', 'data-copy-label=')
        labels['track'] = (f'<track kind="captions" src="{vtt}?v={TAG}" srclang="{lang}" '
                           f'label="{LANGUAGES[lang]}"' + (' default' if ext else '') + '>')
        for page in ['index','support']:
            source = root/(page + ('.template' if ext else '') + '.html')
            template = source.read_text(encoding='utf8')
            template = re.sub(r'{{(\w+)}}', lambda m:html.escape(strings[m[1]]), template)
            labels['alternates'], labels['languages'] = menu(page,lang,strings['language'])
            if page == 'index':
                version, number = TAG.removeprefix('v').split('-')
                intro = re.search(r'<details open><summary>(.*?)</summary>', template)
                if not intro or version not in intro[1] or number not in intro[1]:
                    raise ValueError('Stale update heading in ' + lang)
            if page == 'index' and not all(template.count('@@'+key+'links@@') == 1 for key in files):
                raise ValueError('Incomplete downloads in ' + lang)
            result = re.sub(r'@@(\w+)@@',lambda m:labels[m[1]],template)
            if '@@' in result or '{{' in result or (page == 'index' and movie not in result):
                raise ValueError(f'Incomplete page {page} for {lang}')
            (out / filename(page,lang)).write_text(result,encoding='utf8')
