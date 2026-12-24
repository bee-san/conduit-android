#!/usr/bin/env python3
"""Port of the iOS String Catalogs' translations to the Android app.

  l10n.py wrap  --ios <hermes-conduit checkout>   one-off codemod: wraps UI strings in tr()/trf()
  l10n.py gen   --ios <hermes-conduit checkout>   (re)generates res/values*/l10n_strings.xml,
                                                  the locale list and docs/superpowers/L10N-untranslated.md

iOS keys are the English strings; so are ours. `gen` finds every string literal
in the app that equals (after %@/%lld -> %s) an iOS catalog key and copies the
iOS translations for the 13 other shipped languages. Nothing is machine
translated: a string iOS doesn't have stays English.
"""
import argparse, glob, hashlib, os, re, sys, xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ktlex, catalog

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
SRC = os.path.join(ROOT, 'app/src/main/java/app/conduit/android')
RES = os.path.join(ROOT, 'app/src/main/res')
FOLDER = {'de': 'values-de', 'es': 'values-es', 'fr': 'values-fr', 'id': 'values-in', 'it': 'values-it',
          'ja': 'values-ja', 'ko': 'values-ko', 'pl': 'values-pl', 'pt-BR': 'values-pt-rBR',
          'ru': 'values-ru', 'tr': 'values-tr', 'zh-Hans': 'values-b+zh+Hans', 'zh-Hant': 'values-b+zh+Hant'}

def res_name(pattern):
    return 'l_' + hashlib.sha1(pattern.encode('utf-8')).hexdigest()[:12]

def pattern_of(lit):
    out = []
    for kind, v in lit.parts:
        if kind == 't':
            if '%' in v.replace('%s', ''): return None      # %s: an already-wrapped trf pattern
            out.append(v)
        else: out.append('%s')
    p = ''.join(out)
    if p == '%s' or not re.search(r'[^\W\d_]', p.replace('%s', '')): return None
    if re.fullmatch(r'[a-z0-9_.\-/]+', p): return None         # identifier-like: default, text, on...
    if p != p.strip() or '\n' in p: return None
    return p

def kt_files(sub=''):
    """The app's sources, without the Settings search index: its words are copied from the pages, which are read themselves."""
    files = glob.glob(os.path.join(SRC, sub, '**/*.kt'), recursive=True)
    return sorted(f for f in files if not f.endswith('SettingsSearchIndex.kt'))

def tr_patterns(src):
    """Patterns of the literals handed straight to tr()/trf(), joined across
    `+` concatenations. pattern_of() rejects some of these (newlines, a
    leading space/fragment, a single lowercase word, a bare unit); an explicit
    tr() already says the text is display text, so gen trusts it as a key."""
    lits = ktlex.lex(src)
    out = set()
    for i, lit in enumerate(lits):
        pre = src[max(0, lit.start - 80):lit.start].rstrip()
        if not re.search(r'\btrf?\(\s*$', pre): continue
        parts = []
        j = i
        while j < len(lits):
            parts.append(''.join(v if k == 't' else '%s' for k, v in lits[j].parts))
            if j + 1 < len(lits) and re.fullmatch(r'\s*\+\s*', src[lits[j].end:lits[j + 1].start]):
                j += 1
                continue
            break
        p = ''.join(parts)
        if p and p != '%s' and p.replace('%s', ''): out.add(p)
    return out

# ---------------------------------------------------------------- wrap
NOT_DISPLAY_PRE = re.compile(
    r'(?:\b(?:Log\.\w|header|addHeader|getString|putString|putExtra|getStringExtra|startsWith|endsWith|contains|equals|testTag|'
    r'removePrefix|removeSuffix|split|Regex|toRegex|replace|getBoolean|getInt|Uri\.parse|parse|SimpleDateFormat|'
    r'ofPattern|format|requireNotNull|require|check|error|IllegalArgumentException|IllegalStateException)\(\s*$)'
    r'|(?:\b(?:id|key|route|tag|type|kind|mode|name|value|url|path|uri|action|scheme|host|prefKey|testTag|'
    r'contentType|mime|channel|channelId|group|const val \w+)\s*(?::[^=]+)?=\s*$)'
    r'|(?:@\w+\(\s*$)|(?:==\s*$)|(?:!=\s*$)|(?:\bin\s*$)|(?:\bconst\s+val\s+\w+(?:\s*:\s*\w+)?\s*=\s*$)')
DECL = re.compile(r'^(?P<ind> {0,4})(?:(?:private|internal|public|protected|override|const|lateinit|inline|tailrec|suspend|operator|infix|abstract|open|data|sealed|enum|companion|annotation|@\w+(?:\([^)]*\))?)\s+)*(?P<kw>fun|val|var|class|object|interface)\b')

def stale_scope(src, pos):
    """True when [pos] sits in a property initializer that runs once (top level or class member)."""
    lines = src[:pos].split('\n')
    allines = src.split('\n')
    col0 = None; col4 = None
    for i in range(len(lines) - 1, -1, -1):
        line = lines[i]
        m = DECL.match(line)
        if not m: continue
        ind = len(m.group('ind')); kw = m.group('kw')
        if kw in ('val', 'var') and (re.search(r'\bget\(\)', line) or (i + 1 < len(allines) and allines[i + 1].strip().startswith('get()'))):
            kw = 'fun'                       # a getter runs on every read
        if ind == 4 and col4 is None: col4 = kw
        if ind == 0: col0 = kw; break
    if any(re.match(r'^(?:\w+ )*enum class\b', l) for l in reversed(lines) if l and not l.startswith(' ')):
        # enum entries are built once, at class load
        last0 = next(l for l in reversed(lines) if l and not l.startswith(' ') and re.match(r'^(?:@\w+(?:\([^)]*\))?\s+)*(?:\w+ )*(?:fun|val|var|class|object|interface)\b', l))
        if 'enum class' in last0 and (re.match(r'^\s*\w+\(', lines[-1]) or re.match(r'^\s*[\"\w]', lines[-1]) and not lines[-1].lstrip().startswith(('val','fun','get','return')) and lines[-1].count('(')==0 and lines[-1].count('{')==0 or 'enum class' in lines[-1]) and not any(re.match(r'^    (?:\w+ )*fun\b', l) for l in lines[lines.index(last0):]): return True
    if col0 in ('fun',): return False
    if col0 in ('val', 'var'): return True
    return col4 in ('val', 'var')            # in a class/object: a member val (not a fun)

ALLOW_EXPR = r'(?:[a-z]\w*\.)?(?:label|help|title|subtitle|description|detail|hint|caption|message|placeholder|displayName|displayLabel|menuTitle|header|footer)'
TEXT_EXPR = re.compile(r'(\bText\(\s*(?:text\s*=\s*)?)(' + ALLOW_EXPR + r')(\s*[,)])')

def kstr(text):
    return '"' + text.replace('\\', '\\\\').replace('"', '\\"').replace('$', '\\$').replace('\n', '\\n').replace('\t', '\\t') + '"'

def wrap_file(path, cat, report):
    src = open(path).read()
    lits = ktlex.lex(src)
    edits = []   # (start, end, new)
    for lit in lits:
        pat = pattern_of(lit)
        if pat is None or pat not in cat: continue
        pre = src[max(0, lit.start - 60):lit.start]
        pre_s = pre.rstrip()
        post = src[lit.end:lit.end + 80]
        line_rest = post.split('\n')[0]
        if re.search(r'\btrf?\(\s*$', pre_s): continue
        if NOT_DISPLAY_PRE.search(pre_s + ' ') or NOT_DISPLAY_PRE.search(pre_s):
            report['skipped_context'].append((path, pat)); continue
        if re.match(r'\s*(->|==|!=|\.equals|\bto\b|\bin\b)', post) or re.match(r'\s*(,\s*"[^"\n]*"\s*)*->', line_rest):
            report['skipped_context'].append((path, pat)); continue
        if stale_scope(src, lit.start):
            report['stale'].append((os.path.relpath(path, SRC), pat)); continue
        if lit.has_tpl:
            args = ', '.join(v.strip() for k, v in lit.parts if k == 'e')
            new = 'trf(%s, %s)' % (kstr(pat), args)
            report['uses_trf'] = True
        else:
            new = 'tr(%s)' % kstr(pat)
        edits.append((lit.start, lit.end, new, 'trf' if lit.has_tpl else 'tr'))
    for m in TEXT_EXPR.finditer(src):
        edits.append((m.start(2), m.end(2), 'tr(%s)' % m.group(2), 'tr'))
    if not edits: return 0
    # the dynamic edits can overlap nothing, but check
    edits.sort(key=lambda e: e[0])
    for a, b in zip(edits, edits[1:]):
        assert a[1] <= b[0], (path, a, b)
    out = src
    for s, e, new, _ in reversed(edits): out = out[:s] + new + out[e:]
    need = []
    if any(e[3] == 'tr' for e in edits) and 'import app.conduit.android.data.tr\n' not in out: need.append('import app.conduit.android.data.tr')
    if any(e[3] == 'trf' for e in edits) and 'import app.conduit.android.data.trf\n' not in out: need.append('import app.conduit.android.data.trf')
    if need:
        m = re.search(r'^import ', out, re.M)
        if m: out = out[:m.start()] + '\n'.join(need) + '\n' + out[m.start():]
        else:
            m = re.search(r'^package .*\n', out, re.M)
            out = out[:m.end()] + '\n' + '\n'.join(need) + '\n' + out[m.end():]
    open(path, 'w').write(out)
    return len(edits)

def cmd_wrap(cat):
    report = {'skipped_context': [], 'stale': []}
    total = 0
    for f in kt_files('ui'):
        if f.endswith('AppLanguageController.kt') or f.endswith('AppearanceSettingsScreen.kt'): continue
        n = wrap_file(f, cat, report); total += n
        if n: print('%4d %s' % (n, os.path.relpath(f, SRC)))
    print('wrapped', total, '| left in initializers', len(report['stale']), '| context-skipped', len(report['skipped_context']))

# ---------------------------------------------------------------- stale fixes
CONST_LINE = re.compile(r'^(?P<ind>\s*)(?P<mods>(?:(?:private|internal|public|protected|override)\s+)*)(?:const\s+)?val\s+(?P<name>\w+)(?:\s*:\s*String)?\s*=\s*(?P<lit>"(?:[^"\\$\n]|\\.)*")\s*$')

def fix_consts(path, cat):
    src = open(path).read(); out = []; n = 0
    for line in src.split('\n'):
        m = CONST_LINE.match(line)
        if m:
            lits = ktlex.lex(m.group('lit'))
            p = pattern_of(lits[0]) if lits else None
            if p and p in cat:
                out.append('%s%sval %s: String get() = tr(%s)' % (m.group('ind'), m.group('mods'), m.group('name'), m.group('lit')))
                n += 1; continue
        out.append(line)
    if n:
        t = '\n'.join(out)
        if 'import app.conduit.android.data.tr\n' not in t and not re.search(r'^package app\.conduit\.android\.data\s*$', t, re.M):
            m = re.search(r'^import ', t, re.M)
            t = t[:m.start()] + 'import app.conduit.android.data.tr\n' + t[m.start():]
        open(path, 'w').write(t)
    return n

def split_top(text):
    parts = []; depth = 0; cur = []; i = 0
    while i < len(text):
        c = text[i]
        if c == '"':
            j = i + 1
            while text[j] != '"':
                j += 2 if text[j] == '\\' else 1
            cur.append(text[i:j + 1]); i = j + 1; continue
        if c in '([{': depth += 1
        if c in ')]}': depth -= 1
        if c == ',' and depth == 0: parts.append(''.join(cur)); cur = []
        else: cur.append(c)
        i += 1
    if ''.join(cur).strip(): parts.append(''.join(cur))
    return parts

def match_close(text, i):
    depth = 0
    while i < len(text):
        c = text[i]
        if c == '"':
            i += 1
            while text[i] != '"': i += 2 if text[i] == '\\' else 1
        elif c in '([{': depth += 1
        elif c in ')]}':
            depth -= 1
            if depth == 0: return i
        i += 1
    raise ValueError('unbalanced')

def fix_enums(path, cat):
    src = open(path).read(); n = 0
    pos = 0
    while True:
        m = re.compile(r'enum class (\w+)\(').search(src, pos)
        if not m: break
        pos = m.end()
        try:
            hdr_end = match_close(src, m.end() - 1)
            params = split_top(src[m.end():hdr_end])
            b0 = src.index('{', hdr_end); b1 = match_close(src, b0)
            body = src[b0 + 1:b1]
            semi = None
            depth = 0; k = 0
            while k < len(body):
                c = body[k]
                if c == '"':
                    k += 1
                    while body[k] != '"': k += 2 if body[k] == '\\' else 1
                elif c in '([{': depth += 1
                elif c in ')]}': depth -= 1
                elif c == ';' and depth == 0: semi = k; break
                k += 1
            entries_txt = body[:semi] if semi is not None else body
            entries = []
            for e in split_top(entries_txt):
                em = re.match(r'\s*(?:/\*.*?\*/\s*|//[^\n]*\n\s*)*(\w+)\s*\((.*)\)\s*$', e, re.S)
                if em: entries.append(split_top(em.group(2)))
        except (ValueError, IndexError):
            print('  skipped enum in', os.path.basename(path), m.group(1)); continue
        targets = []
        for i, prm in enumerate(params):
            pm = re.match(r'\s*val\s+(\w+)\s*:\s*String\s*(=.*)?$', prm, re.S)
            if not pm: continue
            ok = False
            for a in entries:
                if i < len(a):
                    lits = ktlex.lex(a[i].strip())
                    if len(lits) == 1 and lits[0].start == 0 and lits[0].end == len(a[i].strip()):
                        p = pattern_of(lits[0])
                        if p and p in cat: ok = True
            if ok: targets.append((i, pm.group(1)))
        if not targets: continue
        new_params = list(params)
        getters = []
        for i, name in targets:
            new_params[i] = params[i].replace('val ' + name, 'private val %sEn' % name, 1)
            getters.append('    val %s: String get() = tr(%sEn)' % (name, name))
        new_hdr = ','.join(new_params)
        if semi is None:
            body2 = body.rstrip() + ';\n' + '\n'.join(getters) + '\n'
        else:
            body2 = body[:semi + 1] + '\n' + '\n'.join(getters) + body[semi + 1:]
        src = src[:m.end()] + new_hdr + src[hdr_end:b0 + 1] + body2 + src[b1:]
        pos = m.end()
        n += len(targets)
        # tr import (data package needs none)
    if n:
        if 'import app.conduit.android.data.tr\n' not in src and not re.search(r'^package app\.conduit\.android\.data\s*$', src, re.M):
            mm = re.search(r'^import ', src, re.M)
            src = src[:mm.start()] + 'import app.conduit.android.data.tr\n' + src[mm.start():]
        open(path, 'w').write(src)
    return n

SKIP_FILES = ('AppLanguageController.kt', 'AppearanceSettingsScreen.kt', 'AppStrings.kt', 'AppLanguage.kt', 'ProfileSettings.kt', 'Parse.kt')

def cmd_rest(cat):
    report = {'skipped_context': [], 'stale': []}
    for sub in ['ui', 'calls', 'voice', 'push', 'data', 'proto', 'net']:
        for f in kt_files(sub):
            if f.endswith(SKIP_FILES): continue
            a = wrap_file(f, cat, report); b = fix_consts(f, cat); c = fix_enums(f, cat)
            if a or b or c: print('%3d wrapped %2d consts %2d enum fields  %s' % (a, b, c, os.path.relpath(f, SRC)))

# ---------------------------------------------------------------- gen
def xml_text(s):
    s = s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')
    s = s.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n').replace('\t', '\\t')
    return '"' + s + '"'

def ph_count(s): return len(re.findall(r'%(?:\d+\$)?s', s))

# Android-only wording where iOS reads the same for two different buttons,
# and Android-only strings the catalogs never had: translated by hand into
# Chinese (the maintainer's languages) until iOS has a translation to copy.
# Every other language keeps English for these, as before.
OVERRIDES = {
    "Play video": {"zh-Hant": "播放影片", "zh-Hans": "播放视频"},
    "Couldn't play this video.": {"zh-Hant": "無法播放這支影片。", "zh-Hans": "无法播放此视频。"},
    "Import google-services.json file": {"zh-Hant": "匯入 google-services.json 檔案", "zh-Hans": "导入 google-services.json 文件"},
    "That file couldn't be read. Choose the google-services.json you downloaded from the Firebase console.": {"zh-Hant": "無法讀取該檔案。請選擇你從 Firebase 主控台下載的 google-services.json。", "zh-Hans": "无法读取该文件。请选择你从 Firebase 控制台下载的 google-services.json。"},
    "Pair all bots": {"zh-Hant": "配對所有機器人", "zh-Hans": "配对所有机器人"},
    "Paired %s of %s bots. Failed: %s": {"zh-Hant": "已配對 %s 個（共 %s 個）機器人。失敗：%s", "zh-Hans": "已配对 %s 个（共 %s 个）机器人。失败：%s"},
    "Cron job": {"zh-Hant": "排程工作", "zh-Hans": "定时任务"},
    "Expand cron job": {"zh-Hant": "展開排程工作", "zh-Hans": "展开定时任务"},
    "Collapse cron job": {"zh-Hant": "收合排程工作", "zh-Hans": "收起定时任务"},
    "The microphone opened but isn't sending any audio. Try again, or choose a different microphone mode in Voice settings.": {"zh-Hant": "麥克風已開啟，但沒有送出任何音訊。請再試一次，或在語音設定中改用其他麥克風模式。", "zh-Hans": "麦克风已打开，但没有发送任何音频。请重试，或在语音设置中改用其他麦克风模式。"},
    "New job": {"zh-Hant": "新增排程", "zh-Hans": "新建排程"},
    "Rings like a phone call when Hermes calls you.": {"zh-Hant": "Hermes 呼叫你時，會像一般電話一樣響起。", "zh-Hans": "Hermes 呼叫你时，会像一般电话一样响起。"},
    "Calls from Hermes you didn't answer.": {"zh-Hant": "你未接聽的 Hermes 來電。", "zh-Hans": "你未接听的 Hermes 来电。"},
    "This bot's chat could not be looked up. Try again.": {"zh-Hant": "找不到這個機器人的聊天室，請再試一次。", "zh-Hans": "找不到这个机器人的聊天室，请再试一次。"},
    "Hermes is waiting on an approval, but Conduit couldn't open that chat. Go back and try again.": {"zh-Hant": "Hermes 正在等待一項核准，但 Conduit 無法開啟該聊天室。請返回後再試一次。", "zh-Hans": "Hermes 正在等待一项批准，但 Conduit 无法打开该聊天室。请返回后重试。"},
    "You are %s, a persistent named agent (profile `%s`) on this machine.": {"zh-Hant": "你是 %s，是一台機器上具名且持續存在的代理程式（設定檔 `%s`）。", "zh-Hans": "你是 %s，是这台机器上具名且持续存在的代理（配置文件 `%s`）。"},
    "Hermes sent a profile the app can't read.": {"zh-Hant": "Hermes 傳回的設定檔無法讀取。", "zh-Hans": "Hermes 返回的配置文件无法读取。"},
    "Could not build a safe Hermes request (invalid toolset name).": {"zh-Hant": "無法建立安全的 Hermes 請求（工具集名稱無效）。", "zh-Hans": "无法建立安全的 Hermes 请求（工具集名称无效）。"},
    "Small": {"zh-Hant": "小", "zh-Hans": "小"},
    "Large": {"zh-Hant": "大", "zh-Hans": "大"},
    "Extra large": {"zh-Hant": "特大", "zh-Hans": "特大"},
    "Monospace": {"zh-Hant": "等寬字體", "zh-Hans": "等宽字体"},
    "The gateway named no session": {"zh-Hant": "閘道器沒有回傳工作階段", "zh-Hans": "网关没有返回会话"},
    "session.context_breakdown returned no breakdown": {"zh-Hant": "session.context_breakdown 沒有回傳明細", "zh-Hans": "session.context_breakdown 没有返回明细"},
    "message.react returned no row": {"zh-Hant": "message.react 沒有回傳該列", "zh-Hans": "message.react 没有返回该行"},
    "session.branch returned no session": {"zh-Hant": "session.branch 沒有回傳工作階段", "zh-Hans": "session.branch 没有返回会话"},
    "Could not build a safe Hermes request (invalid id). The operation was cancelled before any data changed.": {"zh-Hant": "無法建立安全的 Hermes 請求（ID 無效），操作已在任何資料變更前取消。", "zh-Hans": "无法建立安全的 Hermes 请求（ID 无效），操作已在任何数据变更前取消。"},
    "Could not load": {"zh-Hant": "無法載入", "zh-Hans": "无法载入"},
    "The dashboard returned no config.": {"zh-Hant": "主控台沒有回傳設定。", "zh-Hans": "控制台没有返回配置。"},
    "Hermes answered the Pulse feed without a cards list.": {"zh-Hant": "Hermes 回傳的 Pulse 動態缺少卡片清單。", "zh-Hans": "Hermes 返回的 Pulse 动态缺少卡片列表。"},
    "Hermes answered Pulse's settings without saying whether Pulse is on.": {"zh-Hant": "Hermes 回傳的 Pulse 設定沒有說明 Pulse 是否開啟。", "zh-Hans": "Hermes 返回的 Pulse 设置没有说明 Pulse 是否开启。"},
    "Hermes answered what Pulse learned without a lessons list.": {"zh-Hant": "Hermes 回傳的 Pulse 學習內容缺少教訓清單。", "zh-Hans": "Hermes 返回的 Pulse 学习内容缺少经验列表。"},
    "Hermes answered what Pulse left out without its list.": {"zh-Hant": "Hermes 回傳的 Pulse 遺漏內容缺少清單。", "zh-Hans": "Hermes 返回的 Pulse 遗漏内容缺少列表。"},
    "Hermes brought the item up without its card.": {"zh-Hant": "Hermes 提出了該項目，卻沒有附上卡片。", "zh-Hans": "Hermes 提出了该项，却没有附上卡片。"},
    "Hermes answered the suggestion without the suggestion.": {"zh-Hant": "Hermes 回傳的建議不完整，缺少建議內容。", "zh-Hans": "Hermes 返回的建议不完整，缺少建议内容。"},
    "The host has no sync route for this.": {"zh-Hant": "主機沒有此項目的同步路徑。", "zh-Hans": "主机没有此项目的同步路径。"},
    "malformed host key": {"zh-Hant": "主機金鑰格式錯誤", "zh-Hans": "主机密钥格式错误"},
    "key id mismatch": {"zh-Hant": "金鑰 ID 不符", "zh-Hans": "密钥 ID 不符"},
    "Bad credentials": {"zh-Hant": "帳號或密碼錯誤", "zh-Hans": "账号或密码错误"},
    "Not a Hermes dashboard": {"zh-Hant": "不是 Hermes 主控台", "zh-Hans": "不是 Hermes 控制台"},
    "Network error": {"zh-Hant": "網路錯誤", "zh-Hans": "网络错误"},
    "Server error (HTTP %s)": {"zh-Hant": "伺服器錯誤（HTTP %s）", "zh-Hans": "服务器错误（HTTP %s）"},
    "response too large": {"zh-Hant": "回應過大", "zh-Hans": "响应过大"},
    "not found": {"zh-Hant": "找不到", "zh-Hans": "找不到"},
    "invalid dashboard URL: %s": {"zh-Hant": "主控台網址無效：%s", "zh-Hans": "控制台网址无效：%s"},
    "socket is not open": {"zh-Hant": "連線尚未開啟", "zh-Hans": "连接尚未打开"},
    "socket closed before open completed": {"zh-Hant": "連線在開啟完成前已關閉", "zh-Hans": "连接在打开完成前已关闭"},
    "socket closed before frame could be sent": {"zh-Hant": "連線在傳送封包前已關閉", "zh-Hans": "连接在发送数据包前已关闭"},
    "socket closed%s": {"zh-Hant": "連線已關閉%s", "zh-Hans": "连接已关闭%s"},
    "ping failed": {"zh-Hant": "連線測試失敗", "zh-Hans": "连接测试失败"},
    "This bot's chat could not be confirmed. Try again.": {"zh-Hant": "無法確認這個機器人的聊天室，請再試一次。", "zh-Hans": "无法确认这个机器人的聊天室，请再试一次。"},
    "Approvals and questions from Hermes wait on you, so they interrupt.": {"zh-Hant": "Hermes 的核准與問題會等你處理，因此會跳出提醒。", "zh-Hans": "Hermes 的批准与问题会等你处理，因此会弹出提醒。"},
    "Replies, failures and finished tasks from Hermes.": {"zh-Hant": "Hermes 的回覆、失敗與完成的任務。", "zh-Hans": "Hermes 的回复、失败与完成的任务。"},
    "Set the push relay's address first.": {"zh-Hant": "請先設定推播中繼器的位址。", "zh-Hans": "请先设置推送中继器的地址。"},
    "Turn on notifications on this device before pairing.": {"zh-Hant": "配對前，請先在此裝置開啟通知。", "zh-Hans": "配对前，请先在此设备开启通知。"},
    "Pair this phone with this profile first, in Settings > Notifications. Calls stay off until this profile is paired.": {"zh-Hant": "請先在「設定」>「通知」中將這支手機與此設定檔配對。此設定檔完成配對前，Hermes 來電會保持關閉。", "zh-Hans": "请先在“设置”>“通知”中将这部手机与此配置文件配对。此配置文件完成配对前，Hermes 来电会保持关闭。"},
    "Open Notifications settings": {"zh-Hant": "前往通知設定", "zh-Hans": "前往通知设置"},
    "Sign in to your dashboard before pairing.": {"zh-Hant": "配對前，請先登入你的主控台。", "zh-Hans": "配对前，请先登录你的控制台。"},
    "The plugin didn't say which pairing it made.": {"zh-Hant": "外掛沒有說明建立了哪一組配對。", "zh-Hans": "插件没有说明建立了哪一组配对。"},
    "The dashboard didn't take this phone's encryption key.": {"zh-Hant": "主控台沒有接受這支手機的加密金鑰。", "zh-Hans": "控制台没有接受这部手机的加密密钥。"},
    "The push relay's address isn't a URL Conduit can use.": {"zh-Hant": "推播中繼器的位址不是 Conduit 可用的網址。", "zh-Hans": "推送中继器的地址不是 Conduit 可用的网址。"},
    "The push relay must use HTTPS (or this phone's own loopback address).": {"zh-Hant": "推播中繼器必須使用 HTTPS（或這支手機本身的環回位址）。", "zh-Hans": "推送中继器必须使用 HTTPS（或这部手机本身的回环地址）。"},
    "The push relay's answer wasn't one Conduit understands.": {"zh-Hant": "推播中繼器的回應是 Conduit 無法理解的內容。", "zh-Hans": "推送中继器的响应是 Conduit 无法理解的内容。"},
    "The push relay no longer knows this phone. Turn notifications off and on again.": {"zh-Hant": "推播中繼器已不再認識這支手機。請先關閉通知，再重新開啟。", "zh-Hans": "推送中继器已不再识别这部手机。请先关闭通知，再重新开启。"},
    "This relay sends to another app, not Conduit. Check the relay's app id.": {"zh-Hant": "這個中繼器會傳送給其他應用程式，而非 Conduit。請檢查中繼器的應用程式 ID。", "zh-Hans": "这个中继器会发送到其他应用，而非 Conduit。请检查中继器的应用 ID。"},
    "The push relay refused this phone's notification token. Turn notifications off and on again.": {"zh-Hant": "推播中繼器拒絕了這支手機的通知權杖。請先關閉通知，再重新開啟。", "zh-Hans": "推送中继器拒绝了这部手机的通知令牌。请先关闭通知，再重新开启。"},
    "The push relay wants registration proof Conduit couldn't complete. Turn notifications off and on again, then try again.": {"zh-Hant": "推播中繼器要求註冊驗證，但 Conduit 無法完成。請先關閉通知再重新開啟，然後再試一次。", "zh-Hans": "推送中继器要求注册验证，但 Conduit 无法完成。请先关闭通知再重新开启，然后重试。"},
    "The push relay refused this phone's registration proof. Turn notifications off and on again, then try again.": {"zh-Hant": "推播中繼器拒絕了這支手機的註冊驗證。請先關閉通知再重新開啟，然後再試一次。", "zh-Hans": "推送中继器拒绝了这部手机的注册验证。请先关闭通知再重新开启，然后重试。"},
    "The push relay is full. Try again later, or raise the relay's limit.": {"zh-Hant": "推播中繼器已滿。請稍後再試，或提高中繼器的上限。", "zh-Hans": "推送中继器已满。请稍后再试，或提高中继器的上限。"},
    "The push relay is busy right now. Wait a moment, then try again.": {"zh-Hant": "推播中繼器目前忙碌中。請稍候一下再試一次。", "zh-Hans": "推送中继器当前正忙。请稍候再试。"},
    "The push relay refused this request (%s).": {"zh-Hant": "推播中繼器拒絕了此請求（%s）。", "zh-Hans": "推送中继器拒绝了此请求（%s）。"},
    "The push relay refused this request.": {"zh-Hant": "推播中繼器拒絕了此請求。", "zh-Hans": "推送中继器拒绝了此请求。"},
    "The push relay had a problem. Check the relay's logs, then try again.": {"zh-Hant": "推播中繼器發生問題。請檢查中繼器的紀錄後再試一次。", "zh-Hans": "推送中继器出现问题。请检查中继器的日志后重试。"},
    "The push relay didn't accept this request (%s).": {"zh-Hant": "推播中繼器未接受此請求（%s）。", "zh-Hans": "推送中继器未接受此请求（%s）。"},
    "The push relay didn't accept this request.": {"zh-Hant": "推播中繼器未接受此請求。", "zh-Hans": "推送中继器未接受此请求。"},
    "The push relay sent a registration proof to this phone, but it didn't arrive. Check this device's network connection, then try again.": {"zh-Hant": "推播中繼器已將註冊驗證傳送給這支手機，但尚未送達。請檢查此裝置的網路連線後再試一次。", "zh-Hans": "推送中继器已将注册验证发送到这部手机，但尚未送达。请检查此设备的网络连接后重试。"},
    "Conduit couldn't reach the push relay. Check this device's network connection, then try again.": {"zh-Hant": "Conduit 無法連線到推播中繼器。請檢查此裝置的網路連線後再試一次。", "zh-Hans": "Conduit 无法连接到推送中继器。请检查此设备的网络连接后重试。"},
    "This session": {"zh-Hant": "此工作階段", "zh-Hans": "此会话"},
    "Couldn't load Hermes' model catalog.": {"zh-Hant": "無法載入 Hermes 的模型目錄。", "zh-Hans": "无法载入 Hermes 的模型目录。"},
    "Bots Home, New Group Chat and Mention a Bot follow this order. Pinned bots stay first.": {"zh-Hant": "機器人首頁、新群組聊天與「提及機器人」都會依此順序排列；釘選的機器人始終排在最前。", "zh-Hans": "机器人首页、新群组聊天与「提及机器人」都会依此顺序排列；置顶的机器人始终排在最前。"},
    "This Hermes has no Bot Mode yet.": {"zh-Hant": "這個 Hermes 尚未支援機器人模式。", "zh-Hans": "这个 Hermes 尚未支持机器人模式。"},
    "Couldn't load your bots.": {"zh-Hant": "無法載入你的機器人。", "zh-Hans": "无法载入你的机器人。"},
    "No bots yet.": {"zh-Hant": "尚無機器人。", "zh-Hans": "尚无机器人。"},
    "No bots match “%s”.": {"zh-Hant": "沒有符合「%s」的機器人。", "zh-Hans": "没有符合「%s」的机器人。"},
    "This permanently deletes the bot's Hermes profile, with its chats, memory and skills. This can't be undone.": {"zh-Hant": "這會永久刪除此機器人的 Hermes 設定檔，連同其聊天、記憶與技能，且無法復原。", "zh-Hans": "这会永久删除此机器人的 Hermes 配置文件，连同其聊天、记忆与技能，且无法恢复。"},
    "The host rings the phone calls go to at once, with no chat and no model, and says where it went.": {"zh-Hant": "主機會立即撥打電話來電要響的那支手機，不開聊天室、不用模型，並會說明撥打結果。", "zh-Hans": "主机会立即拨打电话来电要响的那部手机，不开聊天室、不用模型，并会说明拨打结果。"},
    "When a job you asked about is done, Hermes calls you so you can talk it through. Your phone rings like a phone call; where it can't, a “Hermes wants to talk” notification comes instead: tap Talk to answer.": {"zh-Hant": "當你問過的工作完成時，Hermes 會打電話給你，讓你直接討論。你的手機會像一般電話一樣響起；無法這樣做時，則會改以「Hermes 想跟你談談」的通知代替：點「接聽」來接聽。", "zh-Hans": "当你问过的工作完成时，Hermes 会打电话给你，让你直接讨论。你的手机会像一般电话一样响起；无法这样做时，则会改以「Hermes 想跟你谈谈」的通知代替：点「接听」来接听。"},
    "On this phone. Off, a “Hermes wants to talk” notification comes instead: tap Talk to answer.": {"zh-Hant": "在這支手機上。關閉時，則會改以「Hermes 想跟你談談」的通知代替：點「接聽」來接聽。", "zh-Hans": "在这部手机上。关闭时，则会改以「Hermes 想跟你谈谈」的通知代替：点「接听」来接听。"},
    "Use the same ringtone as other bots": {"zh-Hant": "與其他機器人使用相同鈴聲", "zh-Hans": "与其他机器人使用相同铃声"},
    "Each bot can ring with its own tone, any sound on this phone.": {"zh-Hant": "每個機器人都能用自己的鈴聲，任選這支手機上的任何聲音。", "zh-Hans": "每个机器人都能用自己的铃声，任选这部手机上的任何声音。"},
    "Calls from %s connect on their own after the wait. Decline while it rings to stop it. A call never answers while you're on another call. Android may keep the call ringing until you tap Answer when the app is closed.": {"zh-Hant": "%s 的來電在等待後會自動接通。響鈴時按拒絕即可停止。你通話中時來電不會自動接聽。App 關閉時，Android 可能會讓電話一直響到你點「接聽」。", "zh-Hans": "%s 的来电在等待后会自动接通。响铃时按拒绝即可停止。你通话中时来电不会自动接听。App 关闭时，Android 可能会让电话一直响到你点「接听」。"},
    "A call you answer starts on the speaker instead of the earpiece, unless headphones or a car are connected. For every bot, on this phone. Takes effect once live voice is added.": {"zh-Hant": "你接聽的來電會從喇叭開始播放，而不是聽筒，除非已連接耳機或車用裝置。適用於每一個機器人，僅限這支手機。加入即時語音後生效。", "zh-Hans": "你接听的来电会从扬声器开始播放，而不是听筒，除非已连接耳机或车载装置。适用于每个机器人，仅限这部手机。加入实时语音后生效。"},
    "Save note": {"zh-Hant": "儲存備註", "zh-Hans": "保存备注"},
    "Hermes didn't take that change. The settings are back as the host keeps them.": {"zh-Hant": "Hermes 沒有接受這項變更，設定已還原為主機保存的內容。", "zh-Hans": "Hermes 没有接受这项变更，设置已还原为主机保存的内容。"},
    "Ask in any chat or voice call: “Call me when the tests finish.” Your phone rings once the job is done, and answering opens that chat.": {"zh-Hant": "在任何聊天室或語音通話中提出：「測試完成時打電話給我。」工作完成後你的手機會響起，接聽就會開啟該聊天室。", "zh-Hans": "在任何聊天室或语音通话中提出：「测试完成时打电话给我。」工作完成后你的手机会响起，接听就会打开该聊天室。"},
    "%s / %s. One line per thing worth a call; Hermes checks it before each call it decides to make.": {"zh-Hant": "%s / %s。每件值得一通電話的事寫一行；Hermes 會在決定撥打前先檢查這些內容。", "zh-Hans": "%s / %s。每件值得一通电话的事写一行；Hermes 会在决定拨打前先检查这些内容。"},
    "Search skills, tools": {"zh-Hant": "搜尋技能、工具", "zh-Hans": "搜索技能、工具"},
    "Text": {"zh-Hant": "文字", "zh-Hans": "文字"},
    "The size and face of chat text on this phone. Every message and reply follows it.": {"zh-Hant": "這支手機上聊天文字的大小與字型。每則訊息與回覆都套用。", "zh-Hans": "这部手机上聊天文字的大小与字体。每条消息与回复都套用。"},
    "Text size": {"zh-Hant": "文字大小", "zh-Hans": "文字大小"},
    "Font style": {"zh-Hant": "字型樣式", "zh-Hans": "字体样式"},
    "Typing": {"zh-Hant": "輸入", "zh-Hans": "输入"},
    "What the keyboard does while you write in the composer.": {"zh-Hant": "你在編輯器中寫字時鍵盤的行為。", "zh-Hans": "你在编辑器中写字时键盘的行为。"},
    "Off, Return starts a new line in your message.": {"zh-Hant": "關閉時，Return 會在訊息中換行。", "zh-Hans": "关闭时，Return 会在消息中换行。"},
    "Autocorrect and capitalise sentences": {"zh-Hant": "自動校正與句首大寫", "zh-Hans": "自动校正与句首大写"},
    "Corrects misspellings and starts each sentence with a capital.": {"zh-Hant": "校正錯字，並讓每個句子以大寫字母開始。", "zh-Hans": "校正错字，并让每个句子以大写字母开始。"},
    "Replies": {"zh-Hant": "回覆", "zh-Hans": "回复"},
    "How a long reply is drawn in the transcript.": {"zh-Hant": "長回覆在記錄中的顯示方式。", "zh-Hans": "长回复在记录中的显示方式。"},
    "Collapse long replies": {"zh-Hant": "折疊長回覆", "zh-Hans": "折叠长回复"},
    "A long reply starts folded, with Show more under it.": {"zh-Hant": "長回覆預設折疊，下方會顯示「顯示更多」。", "zh-Hans": "长回复默认折叠，下方会显示「显示更多」。"},
    "Collapse replies longer than": {"zh-Hant": "折疊超過以下長度的回覆", "zh-Hans": "折叠超过以下长度的回复"},
    "The largest file this phone stages for an upload.": {"zh-Hant": "這支手機暫存上傳的最大檔案。", "zh-Hans": "这部手机暂存上传的最大文件。"},
    "Attachment limit": {"zh-Hant": "附件上限", "zh-Hans": "附件上限"},
    "How the agent's working is shown in the chat.": {"zh-Hant": "代理程式的執行過程在聊天中的顯示方式。", "zh-Hans": "代理程序的执行过程在聊天中的显示方式。"},
    "Show tool steps as": {"zh-Hant": "工具步驟的顯示方式", "zh-Hans": "工具步骤的显示方式"},
    "Show scheduled-job reports in chat": {"zh-Hant": "在聊天中顯示排程工作報告", "zh-Hans": "在聊天中显示定时任务报告"},
    "A scheduled job's report appears in its chat when it runs.": {"zh-Hant": "排程工作執行時，其報告會出現在該聊天室中。", "zh-Hans": "定时任务运行时，其报告会出现在该聊天室中。"},
    "Feedback": {"zh-Hant": "反饋", "zh-Hans": "反馈"},
    "The touches this phone acknowledges.": {"zh-Hant": "這支手機回應的觸控。", "zh-Hans": "这部手机响应的触控。"},
    "A short buzz when a message is sent or held.": {"zh-Hant": "訊息送出或保留時短暫震動。", "zh-Hans": "消息发出或保留时短暂震动。"},
    "No messages yet. Say hello.": {"zh-Hant": "尚無訊息，打聲招呼吧。", "zh-Hans": "尚无消息，打声招呼吧。"},
    "Next, enter the address Hermes gave you on the sign-in screen. Change Connection signs out of this dashboard so you can enter it.": {"zh-Hant": "接著，輸入 Hermes 在登入畫面給你的位址。「變更連線」會登出這個主控台，讓你輸入它。", "zh-Hans": "接着，输入 Hermes 在登录界面给你的地址。「变更连接」会退出这个控制台，让你输入它。"},
    "Your connection": {"zh-Hant": "你的連線", "zh-Hans": "你的连接"},
    "How will this phone reach Hermes?": {"zh-Hant": "這支手機該如何連到 Hermes？", "zh-Hans": "这部手机该如何连到 Hermes？"},
    "Tailscale is installed on the Hermes machine.": {"zh-Hant": "Hermes 電腦上已安裝 Tailscale。", "zh-Hans": "Hermes 电脑上已安装 Tailscale。"},
    "Tailscale is installed on this phone.": {"zh-Hant": "這支手機上已安裝 Tailscale。", "zh-Hans": "这部手机上已安装 Tailscale。"},
    "Saved dashboard · %s": {"zh-Hant": "已儲存的主控台 · %s", "zh-Hans": "已保存的控制台 · %s"},
    "Need help connecting?": {"zh-Hant": "需要幫忙連線？", "zh-Hans": "需要帮助连接？"},
    "Next, enter the address Hermes gave you on the sign-in screen.": {"zh-Hant": "接著，在登入畫面輸入 Hermes 給你的位址。", "zh-Hans": "接着，在登录界面输入 Hermes 给你的地址。"},
    "http://100.x.x.x:9119 or https://…": {"zh-Hant": "http://100.x.x.x:9119 或 https://…", "zh-Hans": "http://100.x.x.x:9119 或 https://…"},
    "Change Connection": {"zh-Hant": "變更連線", "zh-Hans": "变更连接"},
    "Change Connection signs out of this dashboard so you can enter a different address.": {"zh-Hant": "「變更連線」會登出這個主控台，讓你輸入不同的位址。", "zh-Hans": "「变更连接」会退出这个控制台，让你输入不同的地址。"},
    "This Hermes has no Group Chat yet.": {"zh-Hant": "這個 Hermes 尚無群組聊天。", "zh-Hans": "这个 Hermes 尚无群组聊天。"},
    "Disband group chat": {"zh-Hant": "解散群組聊天", "zh-Hans": "解散群组聊天"},
    "Say something. Use @ to address one bot, or @all.": {"zh-Hant": "說點什麼。用 @ 指定某個機器人，或用 @all 指定全部。", "zh-Hans": "说点什么。用 @ 指定某个机器人，或用 @all 指定全部。"},
    "Retry sending: %s": {"zh-Hant": "重新傳送：%s", "zh-Hans": "重新发送：%s"},
    "It stops the room's work and can't be reopened.": {"zh-Hant": "這會停止群組的工作，且無法重新開啟。", "zh-Hans": "这会停止群组的工作，且无法重新开启。"},
    "%s needs approval": {"zh-Hant": "%s 需要核准", "zh-Hans": "%s 需要批准"},
    "Allow once": {"zh-Hant": "允許一次", "zh-Hans": "允许一次"},
    "React": {"zh-Hant": "反應", "zh-Hans": "反应"},
    "This phone": {"zh-Hant": "這支手機", "zh-Hans": "这部手机"},
    "After pairing, run these on the same Hermes profile. First confirm the local relay credential, then send a test. You should receive the test notification on this phone within a few seconds.": {"zh-Hant": "配對後，請在同一個 Hermes 設定檔執行這些步驟。先確認本機中繼器憑證，再傳送測試。你應該會在幾秒內在這支手機上收到測試通知。", "zh-Hans": "配对后，请在同一个 Hermes 配置文件运行这些步骤。先确认本机中继器凭据，再发送测试。你应该会在几秒内在这部手机上收到测试通知。"},
    "Another phone is paired. Pairing here moves its notifications to this one.": {"zh-Hant": "已有另一支手機完成配對。在這裡配對會將其通知移轉到這支手機。", "zh-Hans": "已有另一部手机完成配对。在这里配对会将其通知转移到这部手机。"},
    "Paired. Notifications and calls from %s now come to this phone.": {"zh-Hant": "已配對。來自 %s 的通知與來電現在會送到這支手機。", "zh-Hans": "已配对。来自 %s 的通知与来电现在会送到这部手机。"},
    "No relay is set. Enter your push relay's URL to turn on notifications.": {"zh-Hant": "尚未設定中繼器。輸入你的推播中繼器網址即可開啟通知。", "zh-Hans": "尚未设置中继器。输入你的推送中继器网址即可开启通知。"},
    "Use this phone's time zone (%s)": {"zh-Hant": "使用這支手機的時區（%s）", "zh-Hans": "使用这部手机的时区（%s）"},
    "Hour": {"zh-Hant": "小時", "zh-Hans": "小时"},
    "Minute": {"zh-Hant": "分鐘", "zh-Hans": "分钟"},
    "A chat you pin next goes on top.": {"zh-Hant": "你釘選的下一個聊天室會移到最上方。", "zh-Hans": "你置顶的下一个聊天室会移到最上方。"},
    "Sign out": {"zh-Hant": "登出", "zh-Hans": "退出登录"},
    "Reconnect only reconnects Conduit.": {"zh-Hant": "「重新連線」只會重新連線到 Conduit。", "zh-Hans": "「重新连接」只会重新连接到 Conduit。"},
    "Each dashboard keeps its own sign-in and cookies on this device.": {"zh-Hant": "每個主控台在這台裝置上都有自己的登入資訊與 cookie。", "zh-Hans": "每个控制台在这台设备上都有自己的登录信息与 cookie。"},
    "Dashboards": {"zh-Hant": "主控台", "zh-Hans": "控制台"},
    "Signed in as": {"zh-Hant": "目前登入", "zh-Hans": "当前登录"},
    "This dashboard's saved sign-in and cookies will be deleted from this device.": {"zh-Hant": "這個主控台在此裝置上保存的登入資訊與 cookie 將被刪除。", "zh-Hans": "这个控制台在此设备上保存的登录信息与 cookie 将被删除。"},
    "Sign in to your Hermes dashboard": {"zh-Hant": "登入你的 Hermes 主控台", "zh-Hans": "登录你的 Hermes 控制台"},
    "Dashboard URL": {"zh-Hant": "主控台網址", "zh-Hans": "控制台网址"},
    "Insecure connection: this http:// address isn't on a private or Tailscale network.": {"zh-Hant": "不安全的連線：此 http:// 位址不在私人或 Tailscale 網路中。", "zh-Hans": "不安全的连接：此 http:// 地址不在私人或 Tailscale 网络中。"},
    "Unencrypted connection": {"zh-Hant": "未加密的連線", "zh-Hans": "未加密的连接"},
    "%s is a public address reached over http://, so this connection is not encrypted. Your username, password, session token or Cloudflare secret, if entered, will be sent in cleartext and could be read or changed along the way.": {"zh-Hant": "%s 是公開位址，且透過 http:// 連線，連線本身未加密。若你已輸入使用者名稱、密碼、工作階段權杖或 Cloudflare 密鑰，它們將以明文傳送，可能在傳送途中被讀取或竄改。", "zh-Hans": "%s 是公开地址，并通过 http:// 连接，连接本身未加密。如果你已输入用户名、密码、会话令牌或 Cloudflare 密钥，它们将以明文发送，可能在发送途中被读取或篡改。"},
    "Connect anyway": {"zh-Hant": "仍要連線", "zh-Hans": "仍要连接"},
    "Move to…": {"zh-Hant": "移至…", "zh-Hans": "移至…"},
    "Add a comment": {"zh-Hant": "新增留言", "zh-Hans": "添加评论"},
    "Delete task": {"zh-Hant": "刪除任務", "zh-Hans": "删除任务"},
    "Delete task?": {"zh-Hant": "刪除任務？", "zh-Hans": "删除任务？"},
    "This permanently deletes “%s” and cannot be undone.": {"zh-Hant": "這會永久刪除「%s」，且無法復原。", "zh-Hans": "这会永久删除「%s」，且无法恢复。"},
    "%s. Sorts the table by this column": {"zh-Hant": "%s。依此欄排序表格", "zh-Hans": "%s。依此列排序表格"},
    "Open in Maps": {"zh-Hant": "在地圖中開啟", "zh-Hans": "在地图中打开"},
    "%s lines added, %s lines removed": {"zh-Hant": "新增 %s 行，移除 %s 行", "zh-Hans": "新增 %s 行，删除 %s 行"},
    "YOU'LL NEED": {"zh-Hant": "你會需要", "zh-Hans": "你会需要"},
    "Start timer": {"zh-Hant": "開始計時", "zh-Hans": "开始计时"},
    "Round %s": {"zh-Hant": "第 %s 輪", "zh-Hans": "第 %s 轮"},
    "system default": {"zh-Hant": "系統預設", "zh-Hans": "系统默认"},
    "Share what Health Connect holds": {"zh-Hant": "分享 Health Connect 保存的內容", "zh-Hans": "分享 Health Connect 保存的内容"},
    "Share where you are, at the detail you choose": {"zh-Hant": "以你選擇的詳細程度分享你的位置", "zh-Hans": "以你选择的详细程度分享你的位置"},
    "Your fingerprint, face or screen lock unlocks the saved sign-in when Conduit opens.": {"zh-Hant": "Conduit 開啟時，你的指紋、臉部或螢幕鎖定會解鎖已保存的登入。", "zh-Hans": "Conduit 打开时，你的指纹、面部或屏幕锁定会解锁已保存的登录。"},
    "Unlock with biometrics to open your saved sign-in": {"zh-Hant": "使用生物辨識解鎖已儲存的登入", "zh-Hans": "使用生物识别解锁已保存的登录"},
    "This dashboard is saved, but no screen lock is set up to guard it.": {"zh-Hant": "此儀表板已儲存，但尚未設定螢幕鎖定來保護它。", "zh-Hans": "此仪表板已保存，但尚未设置屏幕锁定来保护它。"},
    "Step %s of 2": {"zh-Hant": "步驟 %s / 2", "zh-Hans": "步骤 %s / 2"},
    "Free to use": {"zh-Hant": "免費使用", "zh-Hans": "免费使用"},
    "Connecting…": {"zh-Hant": "正在連線…", "zh-Hans": "正在连接…"},
    "Scan Code": {"zh-Hant": "掃描代碼", "zh-Hans": "扫描代码"},
    "Point the camera at the code Hermes shows. For an address shown as text, tap it.": {"zh-Hant": "將相機對準 Hermes 顯示的代碼。若顯示的是文字位址，請點它。", "zh-Hans": "将相机对准 Hermes 显示的代码。若显示的是文字地址，请点它。"},
    "That code isn't a dashboard address.": {"zh-Hant": "那個代碼不是主控台位址。", "zh-Hans": "那个代码不是控制台地址。"},
    "This device can't scan codes. Type or paste the address instead.": {"zh-Hant": "這台裝置無法掃描代碼，請改為輸入或貼上位址。", "zh-Hans": "这台设备无法扫描代码，请改为输入或粘贴地址。"},
    "Hermes rings you, ringtones, answer automatically": {"zh-Hant": "Hermes 會打電話給你、鈴聲、自動接聽", "zh-Hans": "Hermes 会打电话给你、铃声、自动接听"},
    "Who can find what your bots hold": {"zh-Hant": "誰能找到你的機器人保存的內容", "zh-Hans": "谁能找到你的机器人保存的内容"},
    "Cloudflare Tunnel (free)": {"zh-Hant": "Cloudflare Tunnel（免費）", "zh-Hans": "Cloudflare Tunnel（免费）"},
    "No Tailscale needed: Cloudflare gives the dashboard a public HTTPS address you enter in Conduit.": {"zh-Hant": "不需要 Tailscale：Cloudflare 會為主控台提供一個公開 HTTPS 位址，輸入 Conduit 即可。", "zh-Hans": "不需要 Tailscale：Cloudflare 会为主控台提供一个公开 HTTPS 地址，输入 Conduit 即可。"},
    "Want a free public address without Tailscale's install? Choose Cloudflare Tunnel.": {"zh-Hant": "想要免費的公開位址又不想安裝 Tailscale？選擇 Cloudflare Tunnel。", "zh-Hans": "想要免费的公开地址又不想安装 Tailscale？选择 Cloudflare Tunnel。"},
    "Reach Hermes with a Cloudflare Tunnel": {"zh-Hant": "用 Cloudflare Tunnel 連到 Hermes", "zh-Hans": "用 Cloudflare Tunnel 连到 Hermes"},
    "A free Cloudflare Tunnel gives Conduit a public HTTPS address for your dashboard — no Tailscale needed:": {"zh-Hant": "免費的 Cloudflare Tunnel 會為你的主控台提供公開 HTTPS 位址，不需要 Tailscale：", "zh-Hans": "免费的 Cloudflare Tunnel 会为你的主控台提供公开 HTTPS 地址，不需要 Tailscale："},
    "cloudflared is installed on the Hermes machine.": {"zh-Hant": "Hermes 電腦上已安裝 cloudflared。", "zh-Hans": "Hermes 电脑上已安装 cloudflared。"},
    "Hermes starts a quick tunnel for the dashboard (cloudflared tunnel --url http://localhost:9119, with your dashboard port), or a named tunnel on your own domain.": {"zh-Hant": "Hermes 會為主控台建立快速隧道（cloudflared tunnel --url http://localhost:9119，請換成你的主控台連接埠），或在你自己的網域上建立命名隧道。", "zh-Hans": "Hermes 会为主控台建立快速隧道（cloudflared tunnel --url http://localhost:9119，请换成你的主控台端口），或在你自己的域名上建立命名隧道。"},
    "A quick tunnel's address changes when it restarts, and anyone who finds it can try to sign in — keep your dashboard password strong. A named tunnel on your own domain (optionally behind Cloudflare Access) is steadier. Conduit itself never exposes your machine; the tunnel runs on the Hermes machine.": {"zh-Hant": "快速通道的位址在重啟後會改變，而且任何人找到它都能試著登入，請保持主控台密碼夠強。自有網域的命名通道（可再加上 Cloudflare Access）更穩定。Conduit 本身不會對外公開你的電腦；通道是在 Hermes 電腦上運行的。", "zh-Hans": "快速隧道的地址在重启后会改变，而且任何人找到它都能尝试登录，请保持控制台密码足够强。自有域名的命名隧道（可再加上 Cloudflare Access）更稳定。Conduit 本身不会对外公开你的电脑；隧道是在 Hermes 电脑上运行的。"},
    "Ask Hermes to set up a Cloudflare Tunnel": {"zh-Hant": "請 Hermes 設定 Cloudflare Tunnel", "zh-Hans": "请 Hermes 设置 Cloudflare Tunnel"},
    "Please put my Hermes dashboard behind a free Cloudflare Tunnel so I can reach Conduit from anywhere without Tailscale: a quick tunnel is fine to start (cloudflared tunnel --url http://localhost:<dashboard port>), or a named tunnel on a domain I own if I have one. Keep dashboard authentication enabled, and tell me the exact HTTPS address to enter in Conduit.": {"zh-Hant": "請幫我的 Hermes 主控台建立免費的 Cloudflare Tunnel，讓我不用 Tailscale 也能隨處使用 Conduit：先用快速通道即可（cloudflared tunnel --url http://localhost:<主控台連接埠>），若我有自有網域則用命名通道。請保持主控台驗證開啟，並告訴我要在 Conduit 輸入的確切 HTTPS 位址。", "zh-Hans": "请帮我的 Hermes 控制台建立免费的 Cloudflare Tunnel，让我不用 Tailscale 也能随处使用 Conduit：先用快速隧道即可（cloudflared tunnel --url http://localhost:<控制台端口>），若我有自有域名则用命名隧道。请保持控制台验证开启，并告诉我要输入的确切 HTTPS 地址。"},
    "Hermes · %s": {"zh-Hant": "Hermes · %s", "zh-Hans": "Hermes · %s"},
    "On your screen": {"zh-Hant": "在你的螢幕上", "zh-Hans": "在你的屏幕上"},
    "Cloudflare Access": {"zh-Hant": "Cloudflare Access", "zh-Hans": "Cloudflare Access"},
    "Only for a dashboard behind Cloudflare Access. Create a service token in Cloudflare Zero Trust and paste its Client ID and secret; the secret stays on this device, bound to this dashboard's address.": {"zh-Hant": "僅適用於位於 Cloudflare Access 後方的主控台。請在 Cloudflare Zero Trust 建立服務權杖，並貼上其 Client ID 與密鑰；密鑰只會留在這台裝置上，並綁定這個主控台的位址。", "zh-Hans": "仅适用于位于 Cloudflare Access 后面的控制台。请在 Cloudflare Zero Trust 创建服务令牌，并粘贴其 Client ID 与密钥；密钥只会留在这台设备上，并绑定这个控制台的地址。"},
    "Saved — leave blank to keep it": {"zh-Hant": "已保存，留空即可保留", "zh-Hans": "已保存，留空即可保留"},
    "Save Cloudflare Access Token": {"zh-Hant": "保存 Cloudflare Access 權杖", "zh-Hans": "保存 Cloudflare Access 令牌"},
    "Clear Cloudflare Access Token": {"zh-Hant": "清除 Cloudflare Access 權杖", "zh-Hans": "清除 Cloudflare Access 令牌"},
    "Reconnect if sign-in was refused.": {"zh-Hant": "若登入被拒絕，請重新連線。", "zh-Hans": "若登录被拒绝，请重新连接。"},
    "If the tunnel sits behind Cloudflare Access, create a service token there and paste its Client ID and secret on the sign-in screen.": {"zh-Hant": "如果通道位於 Cloudflare Access 後方，請在那裡建立服務權杖，並在登入畫面貼上其 Client ID 與密鑰。", "zh-Hans": "如果隧道位于 Cloudflare Access 后面，请在那里创建服务令牌，并在登录界面粘贴其 Client ID 与密钥。"},
    "%s MB": {"zh-Hant": "%s MB", "zh-Hans": "%s MB"},
    "%s agents": {"zh-Hant": "%s 個代理程式", "zh-Hans": "%s 个代理"},
    "%s characters": {"zh-Hant": "%s 個字元", "zh-Hans": "%s 个字符"},
    "%s chars": {"zh-Hant": "%s 個字元", "zh-Hans": "%s 个字符"},
    "%s days ago": {"zh-Hant": "%s 天前", "zh-Hans": "%s 天前"},
    "%s default": {"zh-Hant": "%s預設", "zh-Hans": "%s默认"},
    "%s is now the main gateway for incoming calls.": {"zh-Hant": "%s 現在是來電的主要閘道器。", "zh-Hans": "%s 现在是来电的主要网关。"},
    "%s isn't reachable right now.": {"zh-Hant": "%s 目前無法連線。", "zh-Hans": "%s 目前无法连接。"},
    "%s lines": {"zh-Hant": "%s 行", "zh-Hans": "%s 行"},
    "%s m": {"zh-Hant": "%s 公尺", "zh-Hans": "%s 米"},
    "%s needs these keys set in Hermes: %s": {"zh-Hant": "%s 需要在 Hermes 中設定這些金鑰：%s", "zh-Hans": "%s 需要在 Hermes 中设置这些密钥：%s"},
    "%s new": {"zh-Hant": "%s 個新的", "zh-Hans": "%s 个新的"},
    "%s on %s": {"zh-Hant": "%s 位於 %s", "zh-Hans": "%s 位于 %s"},
    "%s projects": {"zh-Hant": "%s 個專案", "zh-Hans": "%s 个项目"},
    "%s rooms": {"zh-Hant": "%s 個聊天室", "zh-Hans": "%s 个聊天室"},
    "%s saved": {"zh-Hant": "已儲存 %s 個", "zh-Hans": "已保存 %s 个"},
    "%s waiting": {"zh-Hant": "%s 個等待中", "zh-Hans": "%s 个等待中"},
    "10s": {"zh-Hant": "10 秒", "zh-Hans": "10 秒"},
    "1y": {"zh-Hant": "1 年", "zh-Hans": "1 年"},
    "30d": {"zh-Hant": "30 天", "zh-Hans": "30 天"},
    "3s": {"zh-Hant": "3 秒", "zh-Hans": "3 秒"},
    "5s": {"zh-Hant": "5 秒", "zh-Hans": "5 秒"},
    "90d": {"zh-Hant": "90 天", "zh-Hans": "90 天"},
    "A position when you send a message or start a call.": {"zh-Hant": "傳送訊息或開始通話時的位置。", "zh-Hans": "发送消息或开始通话时的位置。"},
    "A private note for this room": {"zh-Hant": "給這個聊天室的私人備註", "zh-Hans": "给这个聊天室的私人备注"},
    "A real-time conversation with Gemini that hands the work to Hermes. Needs the Hermes notifier plugin and Gemini Live credentials on your Hermes server.": {"zh-Hant": "與 Gemini 的即時對話，會將工作交給 Hermes。需要 Hermes 通知外掛和 Hermes 伺服器上的 Gemini Live 憑證。", "zh-Hans": "与 Gemini 的实时对话，会将工作交给 Hermes。需要 Hermes 通知插件和 Hermes 服务器上的 Gemini Live 凭据。"},
    "A real-time conversation with Grok that hands the work to Hermes. Needs the Hermes notifier plugin and a signed-in xAI account or key on your Hermes server.": {"zh-Hant": "與 Grok 的即時對話，會將工作交給 Hermes。需要 Hermes 通知外掛和 Hermes 伺服器上已登入的 xAI 帳號或金鑰。", "zh-Hans": "与 Grok 的实时对话，会将工作交给 Hermes。需要 Hermes 通知插件和 Hermes 服务器上已登录的 xAI 账号或密钥。"},
    "A real-time conversation with Qwen that hands the work to Hermes. Needs the Hermes notifier plugin and a DashScope key on your Hermes server.": {"zh-Hant": "與 Qwen 的即時對話，會將工作交給 Hermes。需要 Hermes 通知外掛和 Hermes 伺服器上的 DashScope 金鑰。", "zh-Hans": "与 Qwen 的实时对话，会将工作交给 Hermes。需要 Hermes 通知插件和 Hermes 服务器上的 DashScope 密钥。"},
    "About Hermes Conduit": {"zh-Hant": "關於 Hermes Conduit", "zh-Hans": "关于 Hermes Conduit"},
    "Above the default, a large file is held in memory while it uploads, so the app can run out of memory on this phone.": {"zh-Hant": "超過預設值時，大檔案會在上傳期間留在記憶體中，這支手機上的應用程式可能會耗盡記憶體。", "zh-Hans": "超过默认时，大文件会在上传期间留在内存中，这部手机上的应用可能会耗尽内存。"},
    "Active model": {"zh-Hant": "目前的模型", "zh-Hans": "当前模型"},
    "Active profile: %s": {"zh-Hant": "目前的設定檔：%s", "zh-Hans": "当前配置文件：%s"},
    "Active transport": {"zh-Hant": "目前的傳輸方式", "zh-Hans": "当前传输方式"},
    "Add Fallback Model": {"zh-Hant": "加入備用模型", "zh-Hans": "添加备用模型"},
    "Add attachment": {"zh-Hant": "加入附件", "zh-Hans": "添加附件"},
    "Add task to %s": {"zh-Hant": "將任務加入 %s", "zh-Hans": "将任务添加到 %s"},
    "Advanced · Push relay": {"zh-Hant": "進階 · 推播中繼器", "zh-Hans": "高级 · 推送中继器"},
    "After pairing with a push relay, run these on your Hermes host to verify delivery:": {"zh-Hant": "與推播中繼器配對後，請在你的 Hermes 主機上執行這些步驟來驗證送達：", "zh-Hans": "与推送中继器配对后，请在你的 Hermes 主机上运行这些步骤来验证送达："},
    "All caught up": {"zh-Hant": "全部處理完畢", "zh-Hans": "全部处理完毕"},
    "Allow Conduit to install apps in Android settings to finish updating.": {"zh-Hant": "請在 Android 設定中允許 Conduit 安裝應用程式，以完成更新。", "zh-Hans": "请在 Android 设置中允许 Conduit 安装应用，以完成更新。"},
    "Allow app installs": {"zh-Hant": "允許安裝應用程式", "zh-Hans": "允许安装应用"},
    "Allow full-screen incoming call notifications and unrestricted background delivery so Hermes can ring reliably.": {"zh-Hant": "允許全螢幕來電通知和不受限制的背景傳送，讓 Hermes 能可靠地響鈴。", "zh-Hans": "允许全屏来电通知和不受限制的后台传送，让 Hermes 能可靠地响铃。"},
    "Allow location all the time": {"zh-Hant": "一律允許使用位置", "zh-Hans": "始终允许使用位置"},
    "An update is available! Version %s": {"zh-Hant": "有可用更新！版本 %s", "zh-Hans": "有可用更新！版本 %s"},
    "Android Data Saver is on, so auto-updates are turned off.": {"zh-Hant": "Android 已開啟資料節省模式，因此自動更新已關閉。", "zh-Hans": "Android 已开启流量节省模式，因此自动更新已关闭。"},
    "Android Notification Channels": {"zh-Hant": "Android 通知通道", "zh-Hans": "Android 通知通道"},
    "Android call delivery": {"zh-Hant": "Android 通話傳送", "zh-Hans": "Android 通话传送"},
    "App Language": {"zh-Hant": "應用程式語言", "zh-Hans": "应用语言"},
    "App information, privacy & saved chats": {"zh-Hant": "應用程式資訊、隱私與已儲存的聊天", "zh-Hans": "应用信息、隐私与已保存的聊天"},
    "App version": {"zh-Hant": "應用程式版本", "zh-Hans": "应用版本"},
    "Ask": {"zh-Hant": "詢問", "zh-Hans": "询问"},
    "Ask %s anything, attach files or photos, or type / to browse commands.": {"zh-Hant": "向 %s 提問、附加檔案或照片，或輸入 / 瀏覽指令。", "zh-Hans": "向 %s 提问、附加文件或照片，或输入 / 浏览命令。"},
    "Ask %s to coordinate tasks, inspect files, or run tools.": {"zh-Hant": "請 %s 協調任務、檢查檔案或執行工具。", "zh-Hans": "请 %s 协调任务、检查文件或运行工具。"},
    "Ask %s…": {"zh-Hant": "詢問 %s…", "zh-Hans": "询问 %s…"},
    "Asks first": {"zh-Hant": "先詢問", "zh-Hans": "先询问"},
    "Attach a file": {"zh-Hant": "附加檔案", "zh-Hans": "附加文件"},
    "Auto-update": {"zh-Hant": "自動更新", "zh-Hans": "自动更新"},
    "Auto-update is off while Data Saver is enabled.": {"zh-Hant": "已啟用資料節省模式時，自動更新會關閉。", "zh-Hans": "启用流量节省模式时，自动更新会关闭。"},
    "Auto-update, release channel & Wi-Fi preference": {"zh-Hant": "自動更新、發布管道與 Wi-Fi 偏好", "zh-Hans": "自动更新、发布渠道与 Wi-Fi 偏好"},
    "Automatic updates": {"zh-Hant": "自動更新", "zh-Hans": "自动更新"},
    "Automatically download new releases and prompt to install": {"zh-Hant": "自動下載新版本並提示安裝", "zh-Hans": "自动下载新版本并提示安装"},
    "Available toolsets from Hermes appear here.": {"zh-Hant": "Hermes 提供的可用工具集會顯示在這裡。", "zh-Hans": "Hermes 提供的可用工具集会显示在这里。"},
    "Basal body temperature": {"zh-Hant": "基礎體溫", "zh-Hans": "基础体温"},
    "Battery": {"zh-Hant": "電池", "zh-Hans": "电池"},
    "Biometric Lock": {"zh-Hant": "生物辨識鎖定", "zh-Hans": "生物识别锁定"},
    "Blood glucose": {"zh-Hant": "血糖", "zh-Hans": "血糖"},
    "Blood oxygen, respiratory rate, blood pressure, body temperature": {"zh-Hant": "血氧、呼吸頻率、血壓、體溫", "zh-Hans": "血氧、呼吸频率、血压、体温"},
    "Board synced": {"zh-Hant": "看板已同步", "zh-Hans": "看板已同步"},
    "Bot Directory": {"zh-Hant": "機器人目錄", "zh-Hans": "机器人目录"},
    "Bot Mode unavailable": {"zh-Hant": "機器人模式無法使用", "zh-Hans": "机器人模式不可用"},
    "Bot Screen": {"zh-Hant": "機器人螢幕", "zh-Hans": "机器人屏幕"},
    "Bots waiting": {"zh-Hant": "等待中的機器人", "zh-Hans": "等待中的机器人"},
    "Briefings, quiet hours & pulse memory": {"zh-Hant": "晨間簡報、安靜時段與 Pulse 記憶", "zh-Hans": "晨间简报、安静时段与 Pulse 记忆"},
    "Brightness": {"zh-Hant": "亮度", "zh-Hans": "亮度"},
    "Bring up to %s of your bots": {"zh-Hant": "帶入最多 %s 個你的機器人", "zh-Hans": "带入最多 %s 个你的机器人"},
    "Brought up": {"zh-Hant": "已提出", "zh-Hans": "已提出"},
    "Browse host files & folders": {"zh-Hant": "瀏覽主機上的檔案與資料夾", "zh-Hans": "浏览主机上的文件与文件夹"},
    "Browse the Skill Hub to install reusable skills for Hermes.": {"zh-Hant": "瀏覽技能中心，為 Hermes 安裝可重複使用的技能。", "zh-Hans": "浏览技能中心，为 Hermes 安装可重复使用的技能。"},
    "Call alerts": {"zh-Hant": "通話提醒", "zh-Hans": "通话提醒"},
    "Call audio & screen": {"zh-Hant": "通話音訊與螢幕", "zh-Hans": "通话音频与屏幕"},
    "Capabilities": {"zh-Hant": "功能", "zh-Hans": "功能"},
    "Cardio fitness (VO2 max)": {"zh-Hant": "心肺功能（VO2 max）", "zh-Hans": "心肺功能（VO2 max）"},
    "Category options": {"zh-Hant": "分類選項", "zh-Hans": "分类选项"},
    "Chat actions": {"zh-Hant": "聊天動作", "zh-Hans": "聊天操作"},
    "Check chats now": {"zh-Hant": "立即檢查聊天", "zh-Hans": "立即检查聊天"},
    "Check your connection and try again.": {"zh-Hant": "請檢查你的連線並再試一次。", "zh-Hans": "请检查你的连接并重试。"},
    "Checking GitHub Releases…": {"zh-Hant": "正在檢查 GitHub 發布版本…", "zh-Hans": "正在检查 GitHub 发布版本…"},
    "Checking your Hermes host directly — no Push Relay URL or Firebase required.": {"zh-Hant": "直接檢查你的 Hermes 主機，不需要推播中繼器網址或 Firebase。", "zh-Hans": "直接检查你的 Hermes 主机，无需推送中继器网址或 Firebase。"},
    "Choices": {"zh-Hant": "選項", "zh-Hans": "选项"},
    "Choose a UnifiedPush distributor first.": {"zh-Hant": "請先選擇 UnifiedPush 分發器。", "zh-Hans": "请先选择 UnifiedPush 分发器。"},
    "Classic voice: hold the microphone button while you speak and let go to send, so pauses never end your turn. Slide away before letting go to cancel. Pressing while Hermes speaks stops the reply. Calls from Hermes stay hands-free.": {"zh-Hant": "經典語音：按住麥克風按鈕說話，放開即傳送，停頓不會結束你的發言。放開前向外滑動即可取消。在 Hermes 說話時按下會停止回覆。Hermes 的來電仍維持免持模式。", "zh-Hans": "经典语音：按住麦克风按钮说话，松开即发送，停顿不会结束你的发言。松开前向外滑动即可取消。在 Hermes 说话时按下会停止回复。Hermes 的来电仍保持免提模式。"},
    "Classic, Live, dictation & Read Aloud": {"zh-Hant": "經典、Live、聽寫與朗讀", "zh-Hans": "经典、Live、听写与朗读"},
    "Clear address": {"zh-Hant": "清除位址", "zh-Hans": "清除地址"},
    "Collapse %s": {"zh-Hant": "折疊 %s", "zh-Hans": "折叠 %s"},
    "Collapse morning brief": {"zh-Hant": "折疊晨間簡報", "zh-Hans": "折叠晨间简报"},
    "Compress now": {"zh-Hant": "立即壓縮", "zh-Hans": "立即压缩"},
    "Conduit for Android is based on Hermes Conduit for iOS by kaishi00, © 2026 kaishi00, used under the MIT License. The permission notice must stay with copies of it, and it is printed in full in the notice page linked below.": {"zh-Hant": "Conduit for Android 以 kaishi00 的 Hermes Conduit for iOS 為基礎，© 2026 kaishi00，依 MIT 授權使用。許可通知必須隨其副本一併保留，並完整列印在下方連結的通知頁面中。", "zh-Hans": "Conduit for Android 以 kaishi00 的 Hermes Conduit for iOS 为基础，© 2026 kaishi00，依 MIT 许可使用。许可声明必须随其副本一并保留，并完整打印在下方链接的声明页面中。"},
    "Conduit notifications": {"zh-Hant": "Conduit 通知", "zh-Hans": "Conduit 通知"},
    "Conduit notifications work": {"zh-Hant": "Conduit 通知正常運作", "zh-Hans": "Conduit 通知可正常工作"},
    "Conduit stops sending health data. Delete what the host already has too?": {"zh-Hant": "Conduit 將停止傳送健康資料。也要刪除主機已保存的資料嗎？", "zh-Hans": "Conduit 将停止发送健康数据。也要删除主机已保存的数据吗？"},
    "Confirm model switch": {"zh-Hant": "確認切換模型", "zh-Hans": "确认切换模型"},
    "Connect to Hermes": {"zh-Hant": "連線到 Hermes", "zh-Hans": "连接到 Hermes"},
    "Connect to Hermes before dictating with Hermes.": {"zh-Hant": "使用 Hermes 聽寫前，請先連線到 Hermes。", "zh-Hans": "使用 Hermes 听写前，请先连接到 Hermes。"},
    "Connect to Hermes to browse its files.": {"zh-Hant": "請先連線到 Hermes 才能瀏覽其檔案。", "zh-Hans": "请先连接到 Hermes 才能浏览其文件。"},
    "Connect to Hermes to load your Kanban board.": {"zh-Hant": "請先連線到 Hermes 才能載入你的 Kanban 看板。", "zh-Hans": "请先连接到 Hermes 才能加载你的 Kanban 看板。"},
    "Connect to Hermes to use group chats.": {"zh-Hant": "請先連線到 Hermes 才能使用群組聊天。", "zh-Hans": "请先连接到 Hermes 才能使用群聊。"},
    "Connecting to %s…": {"zh-Hant": "正在連線到 %s…", "zh-Hans": "正在连接到 %s…"},
    "Copied %s command": {"zh-Hant": "已複製 %s 指令", "zh-Hans": "已复制 %s 命令"},
    "Copy Hermes setup prompt": {"zh-Hant": "複製 Hermes 設定提示詞", "zh-Hans": "复制 Hermes 设置提示词"},
    "Copy code": {"zh-Hant": "複製代碼", "zh-Hans": "复制代码"},
    "Could not install connector: %s": {"zh-Hant": "無法安裝連接器：%s", "zh-Hans": "无法安装连接器：%s"},
    "Could not load connectors: %s": {"zh-Hant": "無法載入連接器：%s", "zh-Hans": "无法加载连接器：%s"},
    "Could not load plugins: %s": {"zh-Hant": "無法載入外掛：%s", "zh-Hans": "无法加载插件：%s"},
    "Could not load skills and tools: %s": {"zh-Hant": "無法載入技能與工具：%s", "zh-Hans": "无法加载技能与工具：%s"},
    "Could not remove connector: %s": {"zh-Hant": "無法移除連接器：%s", "zh-Hans": "无法移除连接器：%s"},
    "Could not switch the model.": {"zh-Hant": "無法切換模型。", "zh-Hans": "无法切换模型。"},
    "Could not update connector: %s": {"zh-Hant": "無法更新連接器：%s", "zh-Hans": "无法更新连接器：%s"},
    "Could not update tool: %s": {"zh-Hant": "無法更新工具：%s", "zh-Hans": "无法更新工具：%s"},
    "Couldn't branch this chat: %s": {"zh-Hant": "無法分支這個聊天：%s", "zh-Hans": "无法分支这个聊天：%s"},
    "Couldn't find your position.": {"zh-Hant": "找不到你的位置。", "zh-Hans": "找不到你的位置。"},
    "Couldn't load Pulse learning": {"zh-Hant": "無法載入 Pulse 學習內容", "zh-Hans": "无法加载 Pulse 学习内容"},
    "Couldn't load left-out items": {"zh-Hant": "無法載入遺漏的項目", "zh-Hans": "无法加载遗漏的项"},
    "Couldn't load the plugin catalog.": {"zh-Hant": "無法載入外掛目錄。", "zh-Hans": "无法加载插件目录。"},
    "Couldn't load your group chats.": {"zh-Hant": "無法載入你的群組聊天。", "zh-Hans": "无法加载你的群聊。"},
    "Couldn't load your group chats: %s": {"zh-Hant": "無法載入你的群組聊天：%s", "zh-Hans": "无法加载你的群聊：%s"},
    "Couldn't open the link. Try again.": {"zh-Hant": "無法開啟連結，請再試一次。", "zh-Hans": "无法打开链接，请重试。"},
    "Couldn't post a test notification. Check Android notification permissions.": {"zh-Hant": "無法發出測試通知，請檢查 Android 通知權限。", "zh-Hans": "无法发出测试通知，请检查 Android 通知权限。"},
    "Couldn't reach the skill hub: %s": {"zh-Hant": "無法連線到技能中心：%s", "zh-Hans": "无法连接到技能中心：%s"},
    "Couldn't read Pulse's settings": {"zh-Hant": "無法讀取 Pulse 的設定", "zh-Hans": "无法读取 Pulse 的设置"},
    "Couldn't read the screen.": {"zh-Hant": "無法讀取畫面。", "zh-Hans": "无法读取屏幕。"},
    "Couldn't register with that UnifiedPush distributor.": {"zh-Hant": "無法向該 UnifiedPush 分發器註冊。", "zh-Hans": "无法向该 UnifiedPush 分发器注册。"},
    "Couldn't register with the UnifiedPush distributor.": {"zh-Hant": "無法向 UnifiedPush 分發器註冊。", "zh-Hans": "无法向 UnifiedPush 分发器注册。"},
    "Couldn't remove paired gateway.": {"zh-Hant": "無法移除已配對的閘道器。", "zh-Hans": "无法移除已配对的网关。"},
    "Couldn't resume Pulse notifications.": {"zh-Hant": "無法恢復 Pulse 通知。", "zh-Hans": "无法恢复 Pulse 通知。"},
    "Couldn't retry.": {"zh-Hant": "無法再試一次。", "zh-Hans": "无法重试。"},
    "Couldn't rotate encryption keys.": {"zh-Hant": "無法輪換加密金鑰。", "zh-Hans": "无法轮换加密密钥。"},
    "Couldn't update the main gateway.": {"zh-Hant": "無法更新主要閘道器。", "zh-Hans": "无法更新主要网关。"},
    "Create Bot": {"zh-Hant": "建立機器人", "zh-Hans": "创建机器人"},
    "Create your first Kanban task to start tracking work.": {"zh-Hant": "建立你的第一個 Kanban 任務，開始追蹤工作。", "zh-Hans": "创建你的第一个 Kanban 任务，开始跟踪工作。"},
    "Create your first bot with its own personality, memory, and tools.": {"zh-Hant": "建立第一個擁有自己個性、記憶和工具的機器人。", "zh-Hans": "创建第一个拥有自己个性、记忆和工具的机器人。"},
    "Custom hex (#RRGGBB)": {"zh-Hant": "自訂十六進位色碼（#RRGGBB）", "zh-Hans": "自定义十六进制色码（#RRGGBB）"},
    "Daily reports": {"zh-Hant": "每日報告", "zh-Hans": "每日报告"},
    "Decrease": {"zh-Hant": "減少", "zh-Hans": "减少"},
    "Deletes what the host kept from this phone and turns sharing off.": {"zh-Hant": "刪除主機為這支手機保存的內容並關閉分享。", "zh-Hans": "删除主机为这部手机保存的内容并关闭共享。"},
    "Delivery status, pairing & E2EE keys": {"zh-Hant": "傳送狀態、配對與 E2EE 金鑰", "zh-Hans": "投递状态、配对与 E2EE 密钥"},
    "Destination": {"zh-Hant": "目的地", "zh-Hans": "目的地"},
    "Dictation & voice messages": {"zh-Hant": "聽寫與語音訊息", "zh-Hans": "听写与语音消息"},
    "Dictation or a call is using the microphone. Read Aloud will work once it ends.": {"zh-Hant": "聽寫或通話正在使用麥克風。結束後朗讀即可運作。", "zh-Hans": "听写或通话正在使用麦克风。结束后朗读即可使用。"},
    "Direct Connection fetches alerts over your encrypted dashboard session. Relay E2EE keys are provisioned automatically if you pair with a push relay.": {"zh-Hant": "直接連線會透過你加密的主控台工作階段抓取提醒。若你與推播中繼器配對，中繼器的 E2EE 金鑰會自動佈建。", "zh-Hans": "直接连接会通过你加密的控制台会话获取提醒。若你与推送中继器配对，中继器的 E2EE 密钥会自动配置。"},
    "Direct Connection is active — no relay gateway pairing is required. Expand Advanced below if you want to pair with a push relay.": {"zh-Hant": "直接連線已啟用，不需要配對中繼閘道器。若要與推播中繼器配對，請展開下方的「進階」。", "zh-Hans": "直接连接已启用，无需配对中继网关。若要与推送中继器配对，请展开下方的“高级”。"},
    "Direct TLS": {"zh-Hant": "直接 TLS", "zh-Hans": "直接 TLS"},
    "Disbanded": {"zh-Hant": "已解散", "zh-Hans": "已解散"},
    "Dismiss error": {"zh-Hant": "關閉錯誤", "zh-Hans": "关闭错误"},
    "Document or file": {"zh-Hant": "文件或檔案", "zh-Hans": "文档或文件"},
    "Download": {"zh-Hant": "下載", "zh-Hans": "下载"},
    "Downloaded APK files are stored in the app cache and cleaned up automatically after updating.": {"zh-Hant": "已下載的 APK 檔案儲存在應用程式快取中，更新後會自動清理。", "zh-Hans": "已下载的 APK 文件存在应用缓存中，更新后会自动清理。"},
    "Downloaded and verified. Tap Install to update Conduit.": {"zh-Hant": "已下載並驗證。點「安裝」即可更新 Conduit。", "zh-Hans": "已下载并验证。点“安装”即可更新 Conduit。"},
    "Downloading": {"zh-Hant": "正在下載", "zh-Hans": "正在下载"},
    "Downloading version %s…": {"zh-Hant": "正在下載版本 %s…", "zh-Hans": "正在下载版本 %s…"},
    "Draft a plan for today": {"zh-Hant": "為今天擬定計畫", "zh-Hans": "为今天拟定计划"},
    "Edit Profile": {"zh-Hant": "編輯設定檔", "zh-Hans": "编辑配置文件"},
    "Edit task": {"zh-Hant": "編輯任務", "zh-Hans": "编辑任务"},
    "Enable Pulse": {"zh-Hant": "啟用 Pulse", "zh-Hans": "启用 Pulse"},
    "Enabled · %s": {"zh-Hant": "已啟用 · %s", "zh-Hans": "已启用 · %s"},
    "Encryption keys rotated. New pushes will use the fresh key.": {"zh-Hant": "加密金鑰已輪換。新的推播將使用新金鑰。", "zh-Hans": "加密密钥已轮换。新的推送将使用新密钥。"},
    "End-to-end encryption": {"zh-Hant": "端對端加密", "zh-Hans": "端对端加密"},
    "Endpoint active": {"zh-Hant": "端點已啟用", "zh-Hans": "端点已启用"},
    "Enter the address": {"zh-Hant": "輸入位址", "zh-Hans": "输入地址"},
    "Enter your dashboard address or scan a QR code printed by Hermes.": {"zh-Hant": "輸入你的主控台位址，或掃描 Hermes 列印的 QR code。", "zh-Hans": "输入你的控制台地址，或扫描 Hermes 打印的 QR 码。"},
    "Expand": {"zh-Hant": "展開", "zh-Hans": "展开"},
    "Expand %s": {"zh-Hant": "展開 %s", "zh-Hans": "展开 %s"},
    "Expand full-screen editor": {"zh-Hant": "展開全螢幕編輯器", "zh-Hans": "展开全屏编辑器"},
    "Expand morning brief": {"zh-Hant": "展開晨間簡報", "zh-Hans": "展开晨间简报"},
    "Files, images & outputs from chats": {"zh-Hant": "聊天中的檔案、圖片與輸出", "zh-Hans": "聊天中的文件、图片与输出"},
    "Filter chats": {"zh-Hant": "篩選聊天", "zh-Hans": "筛选聊天"},
    "Firebase Cloud Messaging and your push relay are ready.": {"zh-Hant": "Firebase Cloud Messaging 與你的推播中繼器已就緒。", "zh-Hans": "Firebase Cloud Messaging 与你的推送中继器已就绪。"},
    "Firebase Cloud Messaging is not configured in this build. Switch to Automatic, Direct Connection, or UnifiedPush.": {"zh-Hant": "此組建未設定 Firebase Cloud Messaging。請切換為「自動」、「直接連線」或 UnifiedPush。", "zh-Hans": "此构建未配置 Firebase Cloud Messaging。请切换为“自动”“直接连接”或 UnifiedPush。"},
    "Firebase is available. Enter a Push Relay URL under Advanced below to enable FCM.": {"zh-Hant": "Firebase 已可用。若要啟用 FCM，請在下方「進階」中輸入推播中繼器網址。", "zh-Hans": "Firebase 已可用。若要启用 FCM，请在下方“高级”中输入推送中继器网址。"},
    "Your own Firebase settings": {"zh-Hant": "你的 Firebase 設定", "zh-Hans": "你的 Firebase 设置"},
    "Firebase is available on this phone.": {"zh-Hant": "Firebase 已在此手機上可用。", "zh-Hans": "Firebase 已在此部手机上可用。"},
    "Firebase is not configured on this phone. Add your own Firebase settings below — only this phone gets them.": {"zh-Hant": "此手機尚未設定 Firebase。在下方加入你自己的 Firebase 設定——只有這支手機會得到它們。", "zh-Hans": "此部手机尚未配置 Firebase。在下方添加你自己的 Firebase 设置——只有这部手机会得到它们。"},
    "Paste google-services.json": {"zh-Hant": "貼上 google-services.json", "zh-Hans": "粘贴 google-services.json"},
    "Paste your Firebase project's google-services.json here, then fill the settings below and save.": {"zh-Hant": "在此貼上你 Firebase 專案的 google-services.json，再填寫下方設定並儲存。", "zh-Hans": "在此粘贴你的 Firebase 项目的 google-services.json，再填写下方设置并保存。"},
    "Fill settings from pasted JSON": {"zh-Hant": "從貼上的 JSON 填入設定", "zh-Hans": "从粘贴的 JSON 填写设置"},
    "Firebase API key": {"zh-Hant": "Firebase API 金鑰", "zh-Hans": "Firebase API 密钥"},
    "Firebase project ID": {"zh-Hant": "Firebase 專案 ID", "zh-Hans": "Firebase 项目 ID"},
    "Firebase sender ID": {"zh-Hant": "Firebase 傳送者 ID", "zh-Hans": "Firebase 发送方 ID"},
    "Firebase app ID": {"zh-Hant": "Firebase 應用程式 ID", "zh-Hans": "Firebase 应用 ID"},
    "Firebase storage bucket (optional)": {"zh-Hant": "Firebase 儲存空間（選用）", "zh-Hans": "Firebase 存储桶（可选）"},
    "Save Firebase settings": {"zh-Hant": "儲存 Firebase 設定", "zh-Hans": "保存 Firebase 设置"},
    "Clear Firebase settings": {"zh-Hant": "清除 Firebase 設定", "zh-Hans": "清除 Firebase 设置"},
    "Show API key": {"zh-Hant": "顯示 API 金鑰", "zh-Hans": "显示 API 密钥"},
    "Hide API key": {"zh-Hant": "隱藏 API 金鑰", "zh-Hans": "隐藏 API 密钥"},
    "Filled Firebase settings from google-services.json. Check them below, then tap Save Firebase settings.": {"zh-Hant": "已從 google-services.json 填入 Firebase 設定。請檢查下方內容，然後點「儲存 Firebase 設定」。", "zh-Hans": "已从 google-services.json 填写 Firebase 设置。请查看下方内容，然后点“保存 Firebase 设置”。"},
    "That google-services.json isn't valid JSON. Paste the file contents again.": {"zh-Hant": "該 google-services.json 不是有效的 JSON。請重新貼上檔案內容。", "zh-Hans": "该 google-services.json 不是有效的 JSON。请重新粘贴文件内容。"},
    "That google-services.json has no Android app matching this app. Download the google-services.json for Conduit and paste it again.": {"zh-Hant": "該 google-services.json 沒有符合此應用程式的 Android 應用程式。請下載 Conduit 的 google-services.json 後再貼上。", "zh-Hans": "该 google-services.json 没有与此应用匹配的 Android 应用。请下载 Conduit 的 google-services.json 后再粘贴。"},
    "That google-services.json is missing required Firebase settings. Paste the complete file again.": {"zh-Hant": "該 google-services.json 缺少必要的 Firebase 設定。請重新貼上完整的檔案。", "zh-Hans": "该 google-services.json 缺少必要的 Firebase 设置。请重新粘贴完整文件。"},
    "Enter the Firebase API key, project ID, sender ID, and app ID, then save.": {"zh-Hant": "請輸入 Firebase API 金鑰、專案 ID、傳送者 ID 與應用程式 ID，然後儲存。", "zh-Hans": "请输入 Firebase API 密钥、项目 ID、发送方 ID 与应用 ID，然后保存。"},
    "Firebase settings saved on this phone.": {"zh-Hant": "Firebase 設定已儲存在此手機上。", "zh-Hans": "Firebase 设置已保存到这部手机。"},
    "Firebase settings cleared from this phone.": {"zh-Hant": "Firebase 設定已從此手機清除。", "zh-Hans": "Firebase 设置已从这部手机清除。"},
    "Couldn't clear the Firebase settings from this phone.": {"zh-Hant": "無法清除此手機上的 Firebase 設定。", "zh-Hans": "无法清除此部手机上的 Firebase 设置。"},
    "These Firebase values stay only on this phone, in the same encrypted store as your pairing settings. They are only needed when this build has no Firebase configuration of its own.": {"zh-Hant": "這些 Firebase 值只會留在此手機上，存放在與配對設定相同的加密儲存空間中。只有在此組建沒有自己的 Firebase 設定時才需要它們。", "zh-Hans": "这些 Firebase 值只会留在这部手机上，存放在与配对设置相同的加密存储中。只有在此构建没有自己的 Firebase 设置时才需要它们。"},
    "Forget everything Pulse learned from your ratings, Do it and Done?": {"zh-Hant": "忘記 Pulse 從你的評分中學到的一切，包括「去做」與「完成」？", "zh-Hans": "忘记 Pulse 从你的评分中学到的一切，包括“去做”与“完成”？"},
    "From “%s”": {"zh-Hant": "來自「%s」", "zh-Hans": "来自“%s”"},
    "Full-screen lock-screen alerts": {"zh-Hant": "全螢幕鎖定畫面提醒", "zh-Hans": "全屏锁屏提醒"},
    "Gemini Live credentials stay on your Hermes server, which mints a short-lived token for each call. The key never reaches this phone.": {"zh-Hant": "Gemini Live 憑證留在你的 Hermes 伺服器上，伺服器會為每通通話鑄造短期權杖。金鑰絕不會到達這支手機。", "zh-Hans": "Gemini Live 凭据留在你的 Hermes 服务器上，服务器会为每通通话签发短期令牌。密钥绝不会到达这部手机。"},
    "Gemini Live currently requires GEMINI_API_KEY or GOOGLE_API_KEY on your Hermes server. The conduit_push plugin does not yet mint Live tokens from a Google AI Ultra OAuth sign-in.": {"zh-Hant": "Gemini Live 目前需要在 Hermes 伺服器上設定 GEMINI_API_KEY 或 GOOGLE_API_KEY。conduit_push 外掛尚未能從 Google AI Ultra OAuth 登入鑄造 Live 權杖。", "zh-Hans": "Gemini Live 目前需要在 Hermes 服务器上设置 GEMINI_API_KEY 或 GOOGLE_API_KEY。conduit_push 插件尚未能从 Google AI Ultra OAuth 登录签发 Live 令牌。"},
    "Gemini Live refused the call: %s": {"zh-Hant": "Gemini Live 拒絕了這通通話：%s", "zh-Hans": "Gemini Live 拒绝了这通通话：%s"},
    "Gemini Live's quota on your Hermes server is used up.": {"zh-Hant": "你的 Hermes 伺服器上 Gemini Live 的配額已用完。", "zh-Hans": "你的 Hermes 服务器上 Gemini Live 的配额已用完。"},
    "Geofence radius": {"zh-Hant": "地理圍欄半徑", "zh-Hans": "地理围栏半径"},
    "Grok Live runs through your Hermes server, which connects to xAI with its own sign-in. The xAI key never reaches this phone.": {"zh-Hant": "Grok Live 透過你的 Hermes 伺服器執行，伺服器會以自己的登入連線到 xAI。xAI 金鑰絕不會到達這支手機。", "zh-Hans": "Grok Live 通过你的 Hermes 服务器运行，服务器会以自己的登录连接到 xAI。xAI 密钥绝不会到达这部手机。"},
    "Group Chat unavailable": {"zh-Hant": "群組聊天無法使用", "zh-Hans": "群聊不可用"},
    "Health Connect has no mobility, symptom or hearing data, and sends no detailed readings, so those groups from the iPhone app aren't here.": {"zh-Hant": "Health Connect 沒有行動、症狀或聽力資料，也不會傳送詳細讀數，因此 iPhone 應用程式中的那些群組在這裡沒有。", "zh-Hans": "Health Connect 没有行动、症状或听力数据，也不会发送详细读数，因此 iPhone 应用中的那些分组在这里没有。"},
    "Health Connect isn't available on this phone.": {"zh-Hant": "這支手機無法使用 Health Connect。", "zh-Hans": "这部手机无法使用 Health Connect。"},
    "Heart rate, resting heart rate, heart rate variability": {"zh-Hant": "心率、靜止心率、心率變異", "zh-Hans": "心率、静息心率、心率变异"},
    "Help me connect my Android phone running Conduit to this Hermes dashboard over Tailscale or HTTPS and print a QR code if available.": {"zh-Hant": "幫我透過 Tailscale 或 HTTPS 將執行 Conduit 的 Android 手機連線到這個 Hermes 主控台，若可用的話請列印 QR code。", "zh-Hans": "帮我通过 Tailscale 或 HTTPS 将运行 Conduit 的 Android 手机连接到这个 Hermes 控制台，如可用请打印 QR 码。"},
    "Help me debug an issue": {"zh-Hant": "幫我除錯一個問題", "zh-Hans": "帮我调试一个问题"},
    "Helpers": {"zh-Hant": "輔助模型", "zh-Hans": "辅助模型"},
    "Hermes": {"zh-Hant": "Hermes", "zh-Hans": "Hermes"},
    "Hermes Conduit": {"zh-Hant": "Hermes Conduit", "zh-Hans": "Hermes Conduit"},
    "Hermes Conduit for Android": {"zh-Hant": "Hermes Conduit for Android", "zh-Hans": "Hermes Conduit for Android"},
    "Hermes Conduit for iOS": {"zh-Hant": "Hermes Conduit for iOS", "zh-Hans": "Hermes Conduit for iOS"},
    "Hermes dashboard": {"zh-Hant": "Hermes 主控台", "zh-Hans": "Hermes 控制台"},
    "Hermes deletes the plugin from the host. It stays loaded until the gateway restarts.": {"zh-Hant": "Hermes 會從主機刪除此外掛。它仍會載入，直到閘道器重新啟動。", "zh-Hans": "Hermes 会从主机删除这个插件。它仍会加载，直到网关重启。"},
    "Hermes didn't answer.": {"zh-Hant": "Hermes 沒有回應。", "zh-Hans": "Hermes 没有回应。"},
    "Hermes forgets this connector's settings for this profile.": {"zh-Hant": "Hermes 會忘記這個連接器在此設定檔中的設定。", "zh-Hans": "Hermes 会忘记这个连接器在此配置文件中的设置。"},
    "Hermes hears only which of your saved places you're at, and your phone's time zone.": {"zh-Hant": "Hermes 只會知道你目前在哪個已儲存的地點，以及你手機的時區。", "zh-Hans": "Hermes 只会知道你目前在哪个已保存地点，以及你手机的时区。"},
    "Hermes is busy right now. Try again in %s seconds.": {"zh-Hant": "Hermes 目前忙碌中，請在 %s 秒後再試一次。", "zh-Hans": "Hermes 目前正忙，请在 %s 秒后重试。"},
    "Hermes learns the names and which one you're at. Where a place is never leaves this phone. A private place is only ever heard as \"a private place\".": {"zh-Hant": "Hermes 會記住這些名稱以及你所在的位置。地點的位置永遠不會離開這支手機。私人地點只會以「一個私人地點」被提及。", "zh-Hans": "Hermes 会记住这些名称以及你所在的位置。地点的位置永远不会离开这部手机。私人地点只会以“一个私人地点”被提及。"},
    "Hermes moves tasks here automatically": {"zh-Hant": "Hermes 會自動將任務移到這裡", "zh-Hans": "Hermes 会自动将任务移到这里"},
    "Hermes setup prompt": {"zh-Hant": "Hermes 設定提示詞", "zh-Hans": "Hermes 设置提示词"},
    "Hermes took too long to finish.": {"zh-Hant": "Hermes 完成所花時間太久。", "zh-Hans": "Hermes 花了太久时间才完成。"},
    "Hide private reminders on Lock Screen": {"zh-Hant": "在鎖定畫面隱藏私人提醒", "zh-Hans": "在锁定屏幕上隐藏私人提醒"},
    "Hide token": {"zh-Hant": "隱藏權杖", "zh-Hans": "隐藏令牌"},
    "Hide why": {"zh-Hant": "隱藏原因", "zh-Hans": "隐藏原因"},
    "Hosted Rooms": {"zh-Hant": "託管聊天室", "zh-Hans": "托管聊天室"},
    "How does %s look in chat?": {"zh-Hant": "%s 在聊天中看起來如何？", "zh-Hans": "%s 在聊天中看起来如何？"},
    "How far back Conduit sends. Older than 30 days needs Health Connect's history permission.": {"zh-Hant": "Conduit 傳送多久之前的資料。超過 30 天需要 Health Connect 的歷史記錄權限。", "zh-Hans": "Conduit 发送多久之前的数据。超过 30 天需要 Health Connect 的历史记录权限。"},
    "Hub updates": {"zh-Hant": "技能中心更新", "zh-Hans": "技能中心更新"},
    "Hue": {"zh-Hant": "色相", "zh-Hans": "色相"},
    "Includes pre-release test builds ahead of stable releases.": {"zh-Hant": "包含比穩定版本更早的預發布測試組建。", "zh-Hans": "包含比稳定版本更早的预发布测试构建。"},
    "Incoming calls ring here": {"zh-Hant": "來電會在這裡響起", "zh-Hans": "来电会在这里响起"},
    "Incoming rings, ringtones & auto-answer": {"zh-Hant": "來電響鈴、鈴聲與自動接聽", "zh-Hans": "来电响铃、铃声与自动接听"},
    "Increase": {"zh-Hant": "增加", "zh-Hans": "增加"},
    "Install a UnifiedPush app such as ntfy, NextPush, or Sunup to receive self-hosted pushes without Google Play Services, then tap Refresh.": {"zh-Hant": "安裝 UnifiedPush 應用程式（如 ntfy、NextPush 或 Sunup），不必透過 Google Play 服務即可接收自架推播，然後點「重新整理」。", "zh-Hans": "安装 UnifiedPush 应用（如 ntfy、NextPush 或 Sunup），无需通过 Google Play 服务即可接收自建推送，然后点“刷新”。"},
    "Install or update Health Connect from Google Play to share health data.": {"zh-Hant": "從 Google Play 安裝或更新 Health Connect 以分享健康資料。", "zh-Hans": "从 Google Play 安装或更新 Health Connect 以共享健康数据。"},
    "Install permission required": {"zh-Hant": "需要安裝權限", "zh-Hans": "需要安装权限"},
    "Installed version": {"zh-Hant": "已安裝的版本", "zh-Hans": "已安装的版本"},
    "Instant locale switch": {"zh-Hant": "即時切換語言地區", "zh-Hans": "即时切换语言地区"},
    "Its bots go back to Other. Nothing else changes.": {"zh-Hant": "它的機器人會回到「其他」。其他內容不會改變。", "zh-Hans": "它的机器人会回到“其他”。其他内容不会改变。"},
    "Jump to bottom": {"zh-Hant": "跳到最下方", "zh-Hans": "跳到最下方"},
    "Just me": {"zh-Hant": "只有我", "zh-Hans": "只有我"},
    "Key ID: %s": {"zh-Hant": "金鑰 ID：%s", "zh-Hans": "密钥 ID：%s"},
    "Keystore E2EE": {"zh-Hant": "Keystore E2EE", "zh-Hans": "Keystore E2EE"},
    "LIVE": {"zh-Hant": "使用中", "zh-Hans": "使用中"},
    "Last checked": {"zh-Hant": "上次檢查時間", "zh-Hans": "上次检查时间"},
    "Last reply": {"zh-Hant": "最後回覆", "zh-Hans": "最后回复"},
    "Last rotated: %s": {"zh-Hant": "上次輪換：%s", "zh-Hans": "上次轮换：%s"},
    "Last synced": {"zh-Hant": "上次同步時間", "zh-Hans": "上次同步时间"},
    "Lead bot": {"zh-Hant": "主導機器人", "zh-Hans": "主导机器人"},
    "Learned preferences": {"zh-Hant": "已學到的偏好", "zh-Hans": "已学习的偏好"},
    "Lessons": {"zh-Hant": "教訓", "zh-Hans": "经验"},
    "License notices": {"zh-Hant": "授權聲明", "zh-Hans": "许可声明"},
    "Live": {"zh-Hant": "即時", "zh-Hans": "实时"},
    "Live Preview": {"zh-Hant": "即時預覽", "zh-Hans": "实时预览"},
    "Location is off for Conduit on this phone.": {"zh-Hant": "這支手機上 Conduit 的位置資訊已關閉。", "zh-Hans": "这部手机上 Conduit 的定位已关闭。"},
    "Lock-screen privacy": {"zh-Hant": "鎖定畫面隱私", "zh-Hans": "锁屏隐私"},
    "Loudness by kind": {"zh-Hant": "依類別的音量", "zh-Hans": "按类别的音量"},
    "MAIN": {"zh-Hant": "主要", "zh-Hans": "主要"},
    "Mark active": {"zh-Hant": "標記為目前使用", "zh-Hans": "标记为当前使用"},
    "Memory & Delegation": {"zh-Hant": "記憶與委派", "zh-Hans": "记忆与委派"},
    "Message %s": {"zh-Hant": "傳訊息給 %s", "zh-Hans": "给 %s 发消息"},
    "Model: %s": {"zh-Hant": "模型：%s", "zh-Hans": "模型：%s"},
    "Models & Providers": {"zh-Hant": "模型與供應商", "zh-Hans": "模型与提供方"},
    "More options": {"zh-Hant": "更多選項", "zh-Hans": "更多选项"},
    "NEW": {"zh-Hant": "新", "zh-Hans": "新"},
    "Needs a key": {"zh-Hant": "需要金鑰", "zh-Hans": "需要密钥"},
    "Needs relay": {"zh-Hant": "需要中繼器", "zh-Hans": "需要中继器"},
    "No Category": {"zh-Hant": "無分類", "zh-Hans": "无分类"},
    "No UnifiedPush distributor installed": {"zh-Hant": "尚未安裝 UnifiedPush 分發器", "zh-Hans": "尚未安装 UnifiedPush 分发器"},
    "No active dashboard": {"zh-Hant": "沒有使用中的主控台", "zh-Hans": "没有正在使用的控制台"},
    "No board to show": {"zh-Hant": "沒有可顯示的看板", "zh-Hans": "没有可显示的看板"},
    "No bots yet": {"zh-Hant": "尚無機器人", "zh-Hans": "暂无机器人"},
    "No chats here yet.": {"zh-Hant": "這裡還沒有聊天。", "zh-Hans": "这里还没有聊天。"},
    "No fallback models.": {"zh-Hant": "沒有備用模型。", "zh-Hans": "没有备用模型。"},
    "No group chats yet": {"zh-Hant": "尚無群組聊天", "zh-Hans": "暂无群聊"},
    "No matching chats": {"zh-Hant": "沒有符合的聊天", "zh-Hans": "没有匹配的聊天"},
    "No matching models found.": {"zh-Hant": "找不到符合的模型。", "zh-Hans": "未找到匹配的模型。"},
    "No messages yet": {"zh-Hant": "尚無訊息", "zh-Hans": "尚无消息"},
    "No models available.": {"zh-Hant": "沒有可用的模型。", "zh-Hans": "没有可用模型。"},
    "No paired gateway found for this profile.": {"zh-Hant": "找不到此設定檔已配對的閘道器。", "zh-Hans": "找不到此配置文件已配对的网关。"},
    "No paired gateways yet. Pair your active profile to receive encrypted push alerts and incoming calls.": {"zh-Hant": "尚無已配對的閘道器。請配對你目前的設定檔，以接收加密推播提醒和來電。", "zh-Hans": "暂无已配对的网关。请配对你当前的配置文件，以接收加密推送提醒和来电。"},
    "No pinned chats": {"zh-Hant": "沒有釘選的聊天", "zh-Hans": "没有置顶的聊天"},
    "No plugins yet": {"zh-Hant": "尚無外掛", "zh-Hans": "暂无插件"},
    "No saved dashboards yet.": {"zh-Hant": "尚無已儲存的主控台。", "zh-Hans": "暂无已保存的控制台。"},
    "No tasks in %s": {"zh-Hant": "%s 中沒有任務", "zh-Hans": "%s 中没有任务"},
    "No tasks yet": {"zh-Hant": "尚無任務", "zh-Hans": "暂无任务"},
    "No unread chats in this profile right now.": {"zh-Hant": "此設定檔目前沒有未讀聊天。", "zh-Hans": "此配置文件目前没有未读聊天。"},
    "None of your bots can join this one.": {"zh-Hant": "你的機器人沒有一個能加入這個聊天室。", "zh-Hans": "你的机器人没有一个能加入这个聊天室。"},
    "Not helpful": {"zh-Hant": "沒有幫助", "zh-Hans": "没有帮助"},
    "Not provisioned": {"zh-Hant": "尚未佈建", "zh-Hans": "尚未配置"},
    "Not responding": {"zh-Hant": "沒有回應", "zh-Hans": "没有响应"},
    "Nothing": {"zh-Hant": "都不分享", "zh-Hans": "都不共享"},
    "Nothing is waiting for your approval or reply right now.": {"zh-Hant": "目前沒有任何內容等你核准或回覆。", "zh-Hans": "目前没有任何内容等你批准或回复。"},
    "Nothing left out": {"zh-Hant": "沒有遺漏任何內容", "zh-Hans": "没有遗漏任何内容"},
    "Nothing was filtered out in the latest Pulse reports.": {"zh-Hant": "最近的 Pulse 報告中沒有內容被篩掉。", "zh-Hans": "最近的 Pulse 报告中没有内容被筛选掉。"},
    "Nudging": {"zh-Hant": "正在提醒", "zh-Hans": "正在提醒"},
    "Off by default": {"zh-Hant": "預設關閉", "zh-Hans": "默认关闭"},
    "Offline": {"zh-Hant": "離線", "zh-Hans": "离线"},
    "On Android this sends a position when you open Conduit. It doesn't follow you in the background or notice saved places yet; with location allowed all the time, Walking past can notice shops near you.": {"zh-Hant": "在 Android 上，這會在你開啟 Conduit 時傳送一個位置。它不會在背景追蹤你，也還不會注意到已儲存的地點；若允許隨時使用位置，「經過時」可以注意到你附近的商店。", "zh-Hans": "在 Android 上，这会在你打开 Conduit 时发送一个位置。它不会在后台跟踪你，也还不会注意到已保存地点；若允许始终使用位置，“路过时”可以注意到你附近的商店。"},
    "On-demand locate, maps & precision consent": {"zh-Hant": "隨需定位、地圖與精確位置同意", "zh-Hans": "按需定位、地图与精确位置同意"},
    "Only update on Wi-Fi": {"zh-Hant": "僅在 Wi-Fi 下更新", "zh-Hans": "仅在 Wi-Fi 下更新"},
    "Open Bot Chat": {"zh-Hant": "開啟機器人聊天", "zh-Hans": "打开机器人聊天"},
    "Open connection setup": {"zh-Hant": "開啟連線設定", "zh-Hans": "打开连接设置"},
    "Open memories": {"zh-Hant": "開啟記憶", "zh-Hans": "打开记忆"},
    "Open source": {"zh-Hant": "開源", "zh-Hans": "开源"},
    "Open source chat": {"zh-Hant": "開源聊天", "zh-Hans": "开源聊天"},
    "Optional — only needed for Firebase (FCM) or relay-backed UnifiedPush. Direct Connection works without a push relay.": {"zh-Hant": "選用——只有 Firebase（FCM）或中繼器支援的 UnifiedPush 才需要。直接連線不需要推播中繼器即可運作。", "zh-Hans": "可选——只有 Firebase（FCM）或中继器支持的 UnifiedPush 才需要。直接连接无需推送中继器即可使用。"},
    "Out of it: %s": {"zh-Hant": "不在其中的有：%s", "zh-Hans": "不在其中的有：%s"},
    "Pair": {"zh-Hant": "配對", "zh-Hans": "配对"},
    "Pair %s": {"zh-Hant": "與 %s 配對", "zh-Hans": "与 %s 配对"},
    "Pair this device before rotating encryption keys.": {"zh-Hant": "輪換加密金鑰前，請先配對這台裝置。", "zh-Hans": "轮换加密密钥前，请先配对这台设备。"},
    "Paired gateways": {"zh-Hant": "已配對的閘道器", "zh-Hans": "已配对的网关"},
    "Passed": {"zh-Hant": "已略過", "zh-Hans": "已跳过"},
    "Password sign-in": {"zh-Hant": "密碼登入", "zh-Hans": "密码登录"},
    "Pause for an hour": {"zh-Hant": "暫停一小時", "zh-Hans": "暂停一小时"},
    "Pause until I turn it back on": {"zh-Hant": "暫停，直到我重新開啟", "zh-Hans": "暂停，直到我重新打开"},
    "Pause until tomorrow": {"zh-Hant": "暫停到明天", "zh-Hans": "暂停到明天"},
    "Paused: sign in to this dashboard again. Health data is sent again once you open Conduit.": {"zh-Hant": "已暫停：請再次登入這個主控台。你開啟 Conduit 後，健康資料會再次傳送。", "zh-Hans": "已暂停：请再次登录这个控制台。你打开 Conduit 后，健康数据会再次发送。"},
    "Pending": {"zh-Hant": "待處理", "zh-Hans": "待处理"},
    "Per-app locale (instant switch)": {"zh-Hant": "個別應用程式語言（即時切換）", "zh-Hans": "单个应用语言（即时切换）"},
    "Photo library": {"zh-Hant": "相片圖庫", "zh-Hans": "照片图库"},
    "Pin Pulse chat": {"zh-Hant": "釘選 Pulse 聊天", "zh-Hans": "置顶 Pulse 聊天"},
    "Pin chat": {"zh-Hant": "釘選聊天", "zh-Hans": "置顶聊天"},
    "Pinned (%s/%s)": {"zh-Hant": "已釘選（%s/%s）", "zh-Hans": "已置顶（%s/%s）"},
    "Places": {"zh-Hant": "地點", "zh-Hans": "地点"},
    "Plan our next steps": {"zh-Hant": "規劃我們的下一步", "zh-Hans": "规划我们的下一步"},
    "Polling sync": {"zh-Hant": "輪詢同步", "zh-Hans": "轮询同步"},
    "Pre-release": {"zh-Hant": "預發布", "zh-Hans": "预发布"},
    "Pre-release build from GitHub": {"zh-Hant": "來自 GitHub 的預發布組建", "zh-Hans": "来自 GitHub 的预发布构建"},
    "Private place": {"zh-Hant": "私人地點", "zh-Hans": "私人地点"},
    "Protect saved dashboards with fingerprint or face": {"zh-Hant": "以指紋或臉部保護已儲存的主控台", "zh-Hans": "用指纹或面部保护已保存的控制台"},
    "Provisioned: %s": {"zh-Hant": "已佈建：%s", "zh-Hans": "已配置：%s"},
    "Pulse adjusts these as you rate cards, or you can pick a level yourself.": {"zh-Hant": "Pulse 會依你對卡片的評分調整這些項目，你也可以自行選擇等級。", "zh-Hans": "Pulse 会根据你对卡片的评分调整这些项，你也可以自行选择等级。"},
    "Pulse can remind you of what you said you'd do at one of your saved places as you get there or leave, bring up something it saved for that moment, and use where you are when it looks things up.": {"zh-Hant": "Pulse 可以在你到達或離開某個已儲存的地點時，提醒你說過要在那裡做的事、提出它為那個時刻保存的內容，並在查詢時使用你的位置。", "zh-Hans": "Pulse 可以在你到达或离开某个已保存地点时，提醒你说过要在那里做的事、提出它为那个时刻保存的内容，并在查询时使用你的位置。"},
    "Pulse is checking your chats now.": {"zh-Hant": "Pulse 正在檢查你的聊天。", "zh-Hans": "Pulse 正在检查你的聊天。"},
    "Pulse is not enabled on this Hermes dashboard.": {"zh-Hant": "此 Hermes 主控台尚未啟用 Pulse。", "zh-Hans": "此 Hermes 控制台尚未启用 Pulse。"},
    "Pulse is quiet today (scheduled weekday). %s.": {"zh-Hant": "Pulse 今天安靜（排定的安靜平日）。%s。", "zh-Hans": "Pulse 今天保持安静（排定的安静工作日）。%s。"},
    "Pulse is quiet today on your scheduled quiet weekday.": {"zh-Hant": "在你排定的安靜平日，Pulse 今天保持安靜。", "zh-Hans": "在你排定的安静工作日，Pulse 今天保持安静。"},
    "Pulse notifications are quiet today.": {"zh-Hant": "Pulse 通知今天保持安靜。", "zh-Hans": "Pulse 通知今天保持安静。"},
    "Pulse notifications are quiet today. %s.": {"zh-Hant": "Pulse 通知今天保持安靜。%s。", "zh-Hans": "Pulse 通知今天保持安静。%s。"},
    "Pulse settings": {"zh-Hant": "Pulse 設定", "zh-Hans": "Pulse 设置"},
    "Pulse unavailable": {"zh-Hant": "Pulse 無法使用", "zh-Hans": "Pulse 不可用"},
    "Push transport": {"zh-Hant": "推播傳輸", "zh-Hans": "推送传输"},
    "Quiet Pulse for today": {"zh-Hant": "今天讓 Pulse 安靜", "zh-Hans": "今天让 Pulse 安静"},
    "Quiet right now": {"zh-Hant": "目前安靜", "zh-Hans": "目前安静"},
    "Quiet times settings": {"zh-Hant": "安靜時段設定", "zh-Hans": "安静时段设置"},
    "Qwen Live credentials stay on your Hermes server (DASHSCOPE_API_KEY), which mints a short-lived token for each call.": {"zh-Hant": "Qwen Live 憑證留在你的 Hermes 伺服器上（DASHSCOPE_API_KEY），伺服器會為每通通話鑄造短期權杖。", "zh-Hans": "Qwen Live 凭据留在你的 Hermes 服务器上（DASHSCOPE_API_KEY），服务器会为每通通话签发短期令牌。"},
    "Radius: %s m": {"zh-Hant": "半徑：%s 公尺", "zh-Hans": "半径：%s 米"},
    "Read chats, track promises, and surface cards on the Pulse screen.": {"zh-Hant": "讀取聊天、追蹤承諾，並在 Pulse 畫面顯示卡片。", "zh-Hans": "读取聊天、跟踪承诺，并在 Pulse 界面显示卡片。"},
    "Reads each reply in the open chat as it arrives, whether you typed or dictated the message. Stop it from the player or the speaker button. A reading starts only while Conduit is on screen, then carries on with the phone locked.": {"zh-Hant": "會朗讀目前開啟聊天中到達的每一則回覆，不論訊息是你輸入還是聽寫的。可從播放器或喇叭按鈕停止。朗讀只會在 Conduit 畫面開啟時開始，然後會在手機鎖定後繼續。", "zh-Hans": "会朗读当前打开聊天中到达的每条回复，不论消息是你输入的还是听写的。可从播放器或扬声器按钮停止。朗读只会在 Conduit 界面打开时开始，然后会在手机锁定时继续。"},
    "Ready for Direct Connection with zero Push Relay setup. Turn on Notifications to start immediately.": {"zh-Hant": "已準備好使用直接連線，不需設定任何推播中繼器。開啟通知即可立即開始。", "zh-Hans": "已准备好使用直接连接，无需设置任何推送中继器。打开通知即可立即开始。"},
    "Ready on this Hermes server (%s · %s).": {"zh-Hant": "在此 Hermes 伺服器上已就緒（%s · %s）。", "zh-Hans": "在此 Hermes 服务器上已就绪（%s · %s）。"},
    "Ready on this Hermes server (%s).": {"zh-Hant": "在此 Hermes 伺服器上已就緒（%s）。", "zh-Hans": "在此 Hermes 服务器上已就绪（%s）。"},
    "Ready on this Hermes server.": {"zh-Hant": "在此 Hermes 伺服器上已就緒。", "zh-Hans": "在此 Hermes 服务器上已就绪。"},
    "Ready when you are": {"zh-Hant": "隨時待命", "zh-Hans": "随时待命"},
    "Reasoning effort": {"zh-Hant": "推理強度", "zh-Hans": "推理强度"},
    "Receives stable GitHub releases.": {"zh-Hant": "接收穩定的 GitHub 發布版本。", "zh-Hans": "接收稳定的 GitHub 发布版本。"},
    "Recurring runs, blueprints & schedules": {"zh-Hant": "定期執行、藍圖與排程", "zh-Hans": "定期运行、蓝图与日程安排"},
    "Refresh Board": {"zh-Hant": "重新整理看板", "zh-Hans": "刷新看板"},
    "Refresh board": {"zh-Hant": "重新整理看板", "zh-Hans": "刷新看板"},
    "Refresh distributors": {"zh-Hant": "重新整理分發器", "zh-Hans": "刷新分发器"},
    "Refresh scheduled jobs": {"zh-Hant": "重新整理排程任務", "zh-Hans": "刷新定时任务"},
    "Release channel": {"zh-Hant": "發布管道", "zh-Hans": "发布渠道"},
    "Remove %s (%s) from %s push notifications? You can pair it again anytime.": {"zh-Hant": "要將 %s（%s）從 %s 推播通知中移除嗎？你隨時可以再次配對它。", "zh-Hans": "要将 %s（%s）从 %s 推送通知中移除吗？你随时可以再次配对它。"},
    "Remove last": {"zh-Hant": "移除最後一個", "zh-Hans": "移除最后一个"},
    "Remove paired gateway": {"zh-Hant": "移除已配對的閘道器", "zh-Hans": "移除已配对的网关"},
    "Removed %s from paired gateways.": {"zh-Hant": "已將 %s 從已配對的閘道器中移除。", "zh-Hans": "已将 %s 从已配对的网关中移除。"},
    "Reopen chat": {"zh-Hant": "重新開啟聊天", "zh-Hans": "重新打开聊天"},
    "Replied": {"zh-Hant": "已回覆", "zh-Hans": "已回复"},
    "Replies are spoken by the text to speech your Hermes uses. If it can't speak a reply, this phone does.": {"zh-Hant": "回覆會由你的 Hermes 使用的文字轉語音朗讀。若它無法朗讀回覆，這支手機會代勞。", "zh-Hans": "回复会由你的 Hermes 使用的文字转语音朗读。若它无法朗读回复，这部手机会代劳。"},
    "Replies are spoken with the voices built into Android, on this phone. Nothing to set up or pay for on Hermes.": {"zh-Hant": "回覆會用 Android 內建的聲音朗讀，就在這支手機上。不需要在 Hermes 上設定或付費。", "zh-Hans": "回复会用 Android 内置的声音朗读，就在这部手机上。无需在 Hermes 上设置或付费。"},
    "Report times: %s": {"zh-Hant": "報告時間：%s", "zh-Hans": "报告时间：%s"},
    "Repository": {"zh-Hant": "儲存庫", "zh-Hans": "仓库"},
    "Restart Hermes' gateway for this change to take effect.": {"zh-Hant": "請重新啟動 Hermes 的閘道器，讓這項變更生效。", "zh-Hans": "请重启 Hermes 的网关，让这项变更生效。"},
    "Resuming…": {"zh-Hant": "正在恢復…", "zh-Hans": "正在恢复…"},
    "Retry can't resend attached files.": {"zh-Hant": "無法以重試方式重新傳送附加檔案。", "zh-Hans": "无法通过重试重新发送附加文件。"},
    "Ringtones & auto-answer": {"zh-Hant": "鈴聲與自動接聽", "zh-Hans": "铃声与自动接听"},
    "Room Invites": {"zh-Hant": "聊天室邀請", "zh-Hans": "聊天室邀请"},
    "Rotate Keys Now": {"zh-Hant": "立即輪換金鑰", "zh-Hans": "立即轮换密钥"},
    "Rotating Keys…": {"zh-Hant": "正在輪換金鑰…", "zh-Hans": "正在轮换密钥…"},
    "Run `hermes dashboard` on your computer (port 9119), or `hermes webapp` (port 9120). With Tailscale on both devices, use the computer's 100.x address or its .ts.net name. On the same Wi-Fi, use its LAN address. Anywhere else, use an https:// address behind a reverse proxy.": {"zh-Hant": "在你的電腦上執行 `hermes dashboard`（連接埠 9119），或 `hermes webapp`（連接埠 9120）。若兩台裝置都已安裝 Tailscale，請使用電腦的 100.x 位址或其 .ts.net 名稱。在同一個 Wi-Fi 上，請使用其區網位址。在其他任何地方，請使用反向代理後方的 https:// 位址。", "zh-Hans": "在你的电脑上运行 `hermes dashboard`（端口 9119），或 `hermes webapp`（端口 9120）。若两台设备都已安装 Tailscale，请使用电脑的 100.x 地址或其 .ts.net 名称。在同一 Wi-Fi 上，请使用其局域网地址。在其他任何地方，请使用反向代理后面的 https:// 地址。"},
    "Running %s…": {"zh-Hant": "正在執行 %s…", "zh-Hans": "正在运行 %s…"},
    "Same": {"zh-Hant": "相同", "zh-Hans": "相同"},
    "Saturation": {"zh-Hant": "飽和度", "zh-Hans": "饱和度"},
    "Save Fallback Models": {"zh-Hant": "儲存備用模型", "zh-Hans": "保存备用模型"},
    "Save Relay URL": {"zh-Hant": "儲存中繼器網址", "zh-Hans": "保存中继器网址"},
    "Saved (%s)": {"zh-Hant": "已儲存（%s）", "zh-Hans": "已保存（%s）"},
    "Saved dashboards": {"zh-Hant": "已儲存的主控台", "zh-Hans": "已保存的控制台"},
    "Saved place": {"zh-Hant": "已儲存的地點", "zh-Hans": "已保存的地点"},
    "Saved places (%s/%s)": {"zh-Hant": "已儲存的地點（%s/%s）", "zh-Hans": "已保存的地点（%s/%s）"},
    "Say the phrase while Conduit is open to start voice on this profile. Listening runs on this phone, stops during calls and in the background, and the microphone indicator stays on while it listens.": {"zh-Hant": "在 Conduit 開啟時說出短語，即可在這個設定檔上啟動語音。聆聽會在這支手機上執行，通話期間和背景中停止，聆聽時麥克風指示燈會保持開啟。", "zh-Hans": "在 Conduit 打开时说出短语，即可在这个配置文件上启动语音。聆听会在这部手机上运行，通话期间和后台会停止，聆听时麦克风指示灯会保持开启。"},
    "Scan QR code": {"zh-Hant": "掃描 QR code", "zh-Hans": "扫描 QR 码"},
    "Scan a sign-in QR code": {"zh-Hant": "掃描登入 QR code", "zh-Hans": "扫描登录 QR 码"},
    "Scheduled Jobs": {"zh-Hant": "排程任務", "zh-Hans": "定时任务"},
    "Scheduled, Running & Review are Hermes-controlled": {"zh-Hant": "「已排程」、「執行中」與「待檢視」由 Hermes 控制", "zh-Hans": "“已排期”“运行中”与“待查看”由 Hermes 控制"},
    "Sealed end to end": {"zh-Hant": "端對端加密密封", "zh-Hans": "端对端加密密封"},
    "Sealed push encryption keys are provisioned automatically when you pair this phone with your Hermes profile.": {"zh-Hant": "當你將這支手機與你的 Hermes 設定檔配對時，密封推播的加密金鑰會自動佈建。", "zh-Hans": "当你将这部手机与你的 Hermes 配置文件配对时，密封推送的加密密钥会自动配置。"},
    "Sealed · %s active": {"zh-Hant": "已密封 · %s 個作用中", "zh-Hans": "已密封 · %s 个作用中"},
    "Search chats": {"zh-Hant": "搜尋聊天", "zh-Hans": "搜索聊天"},
    "Search models or enter ID": {"zh-Hant": "搜尋模型或輸入 ID", "zh-Hans": "搜索模型或输入 ID"},
    "Search past chats": {"zh-Hant": "搜尋過往聊天", "zh-Hans": "搜索过往聊天"},
    "Search skills, tools, connectors, plugins": {"zh-Hant": "搜尋技能、工具、連接器、外掛", "zh-Hans": "搜索技能、工具、连接器、插件"},
    "See all": {"zh-Hant": "查看全部", "zh-Hans": "查看全部"},
    "Select a UnifiedPush distributor below (ntfy, NextPush, or Sunup) to receive self-hosted pushes.": {"zh-Hant": "請在下方選擇 UnifiedPush 分發器（ntfy、NextPush 或 Sunup），接收自架推播。", "zh-Hans": "请在下方选择 UnifiedPush 分发器（ntfy、NextPush 或 Sunup），接收自建推送。"},
    "Send Test Notification": {"zh-Hant": "傳送測試通知", "zh-Hans": "发送测试通知"},
    "Server-owned workspaces & project folders": {"zh-Hant": "伺服器擁有的工作區與專案資料夾", "zh-Hans": "服务器所属工作区与项目文件夹"},
    "Set as Main": {"zh-Hant": "設為主要", "zh-Hans": "设为主要"},
    "Set up Pulse chat": {"zh-Hant": "設定 Pulse 聊天", "zh-Hans": "设置 Pulse 聊天"},
    "Setup prompt copied": {"zh-Hant": "設定提示詞已複製", "zh-Hans": "设置提示词已复制"},
    "Shares": {"zh-Hant": "分享", "zh-Hans": "共享"},
    "Sharing": {"zh-Hant": "分享", "zh-Hans": "共享"},
    "Sharing is bound to another dashboard or profile than the one you're signed in to, so nothing is sent from here. Open that one, or delete the location data below to start over.": {"zh-Hant": "分享綁定的是另一個主控台或設定檔，不是你目前登入的那個，因此這裡不會傳送任何內容。請開啟那一個，或刪除下方的定位資料重新開始。", "zh-Hans": "共享绑定的是另一个控制台或配置文件，不是你当前登录的那个，因此这里不会发送任何内容。请打开那个，或删除下方的定位数据重新开始。"},
    "Sharing is off.": {"zh-Hant": "分享已關閉。", "zh-Hans": "共享已关闭。"},
    "Sharing with %s": {"zh-Hant": "正在與 %s 分享", "zh-Hans": "正在与 %s 共享"},
    "Show more (%s lines remaining)": {"zh-Hant": "顯示更多（還剩 %s 行）", "zh-Hans": "显示更多（还剩 %s 行）"},
    "Show more (%s rows remaining)": {"zh-Hant": "顯示更多（還剩 %s 列）", "zh-Hans": "显示更多（还剩 %s 行）"},
    "Show more (~%s KB remaining)": {"zh-Hant": "顯示更多（還剩約 %s KB）", "zh-Hans": "显示更多（还剩约 %s KB）"},
    "Show token": {"zh-Hant": "顯示權杖", "zh-Hans": "显示令牌"},
    "Signing in…": {"zh-Hant": "正在登入…", "zh-Hans": "正在登录…"},
    "Signs out of %s and all its profiles on this device.": {"zh-Hant": "登出 %s 以及這台裝置上的所有設定檔。", "zh-Hans": "退出登录 %s 以及这台设备上的所有配置文件。"},
    "Signs out of this Hermes dashboard and all its profiles on this device.": {"zh-Hant": "登出這個 Hermes 主控台以及這台裝置上的所有設定檔。", "zh-Hans": "退出登录这个 Hermes 控制台以及这台设备上的所有配置文件。"},
    "Skills, tools, connectors & plugins": {"zh-Hant": "技能、工具、連接器與外掛", "zh-Hans": "技能、工具、连接器与插件"},
    "Smaller jobs Hermes does beside the chat. Each follows the chat's model unless you pick another.": {"zh-Hant": "Hermes 在聊天之外處理的較小工作。每個工作預設跟隨聊天的模型，除非你另行選擇。", "zh-Hans": "Hermes 在聊天之外处理的较小任务。每个任务默认跟随聊天的模型，除非你另行选择。"},
    "Something went wrong.": {"zh-Hant": "出了點問題。", "zh-Hans": "出了点问题。"},
    "Sound, vibration, and priority per alert category": {"zh-Hant": "每種提醒類別的聲音、震動與優先級", "zh-Hans": "每种提醒类别的声音、震动与优先级"},
    "Speech server & Local Live": {"zh-Hant": "語音伺服器與本機 Live", "zh-Hans": "语音服务器与本地 Live"},
    "Stable": {"zh-Hant": "穩定", "zh-Hans": "稳定"},
    "Start a conversation with %s or switch profiles above.": {"zh-Hant": "與 %s 開始對話，或切換上方的設定檔。", "zh-Hans": "与 %s 开始对话，或切换上方的配置文件。"},
    "Start guided setup": {"zh-Hant": "開始引導式設定", "zh-Hans": "开始引导式设置"},
    "Start one with two or more bots.": {"zh-Hant": "用兩個或以上機器人開始一個。", "zh-Hans": "用两个或更多机器人开始一个。"},
    "Start over?": {"zh-Hant": "重新開始？", "zh-Hans": "重新开始？"},
    "Steered": {"zh-Hant": "轉向", "zh-Hans": "转向"},
    "Steps, distance, active energy, flights climbed": {"zh-Hant": "步數、距離、活動能量與爬樓層數", "zh-Hans": "步数、距离、活动能量与爬楼层数"},
    "Still open": {"zh-Hant": "仍未關閉", "zh-Hans": "仍未关闭"},
    "Subagents": {"zh-Hant": "子代理程式", "zh-Hans": "子代理"},
    "Subagents have no fallback.": {"zh-Hant": "子代理程式沒有備用模型。", "zh-Hans": "子代理没有备用模型。"},
    "Subscription": {"zh-Hant": "訂閱", "zh-Hans": "订阅"},
    "Summarize my workspace": {"zh-Hant": "總結我的工作區", "zh-Hans": "总结我的工作区"},
    "Summarize recent updates": {"zh-Hant": "總結最近的更新", "zh-Hans": "总结最近的更新"},
    "Supports reasoning": {"zh-Hant": "支援推理", "zh-Hans": "支持推理"},
    "Switch active Hermes profile": {"zh-Hant": "切換目前的 Hermes 設定檔", "zh-Hans": "切换当前的 Hermes 配置文件"},
    "Switch dashboard": {"zh-Hant": "切換主控台", "zh-Hans": "切换控制台"},
    "Switch to list view": {"zh-Hant": "切換為清單檢視", "zh-Hans": "切换为列表视图"},
    "Switch to thumbnail grid": {"zh-Hant": "切換為縮圖網格", "zh-Hans": "切换为缩略图网格"},
    "Switch, rename or sign out dashboards": {"zh-Hant": "切換、重新命名或登出主控台", "zh-Hans": "切换、重命名或退出登录控制台"},
    "TLS verification is always enforced. Credentials are encrypted on this device and never written to plain preferences.": {"zh-Hant": "一律強制 TLS 驗證。憑證會加密儲存在這台裝置上，絕不會寫入明文偏好設定。", "zh-Hans": "始终强制 TLS 验证。凭据会加密保存在这台设备上，绝不会写入明文首选项。"},
    "Takes part": {"zh-Hant": "參與其中", "zh-Hans": "参与其中"},
    "Tap New to bring bots together in a group chat.": {"zh-Hant": "點「新增」即可在群組聊天中聚集機器人。", "zh-Hans": "点“新建”即可在群聊中聚集机器人。"},
    "Test notification sent. Check your notification shade.": {"zh-Hant": "測試通知已傳送，請查看你的通知欄。", "zh-Hans": "测试通知已发送，请查看你的通知栏。"},
    "That address isn't a Hermes dashboard.": {"zh-Hant": "那個位址不是 Hermes 主控台。", "zh-Hans": "那个地址不是 Hermes 控制台。"},
    "The Hermes dashboard isn't reachable (HTTP 502). Check that it is running.": {"zh-Hant": "無法連線到 Hermes 主控台（HTTP 502）。請確認它正在執行。", "zh-Hans": "无法连接到 Hermes 控制台（HTTP 502）。请确认它正在运行。"},
    "The connection to %s was lost.": {"zh-Hant": "與 %s 的連線已中斷。", "zh-Hans": "与 %s 的连接已断开。"},
    "The line icons follow the Lucide set (ISC License). Conduit also uses open-source libraries, including Jetpack Compose, OkHttp, Coil, Tink and Firebase Cloud Messaging, under the Apache License 2.0.": {"zh-Hant": "線條圖示採用 Lucide 圖示集（ISC 授權）。Conduit 也使用開源函式庫，包括 Jetpack Compose、OkHttp、Coil、Tink 與 Firebase Cloud Messaging，依 Apache License 2.0 授權。", "zh-Hans": "线条图标采用 Lucide 图标集（ISC 许可）。Conduit 也使用开源库，包括 Jetpack Compose、OkHttp、Coil、Tink 与 Firebase Cloud Messaging，依 Apache License 2.0 许可。"},
    "The orb on the live call screen moves with the call. Turn this off for a still orb that uses less battery. Applies to this device.": {"zh-Hant": "即時通話畫面上的光球會隨通話移動。關閉此項可使用靜止的光球，並減少耗電。僅適用於這台裝置。", "zh-Hans": "实时通话界面上的光球会随通话移动。关闭此项可使用静止的光球，并减少耗电。仅适用于这台设备。"},
    "The screen stays on while a voice conversation is open. When off, the phone locks on its usual timer. Applies to this device.": {"zh-Hant": "語音對話開啟時，螢幕會保持開啟。關閉時，手機會按平常的計時器鎖定。僅適用於這台裝置。", "zh-Hans": "语音对话打开时，屏幕会保持开启。关闭时，手机会按平常的计时器锁定。仅适用于这台设备。"},
    "The screen's answer couldn't be read.": {"zh-Hant": "無法讀取畫面的回覆。", "zh-Hans": "无法读取屏幕的回答。"},
    "The search didn't finish: %s": {"zh-Hant": "搜尋未完成：%s", "zh-Hans": "搜索未完成：%s"},
    "The words sent with a voice message, which are what Hermes reads. Choose another engine here to keep dictation on this phone while voice messages use Hermes, or the other way round.": {"zh-Hant": "語音訊息會傳送的字詞，也就是 Hermes 讀取的內容。在此選擇另一個引擎，可讓聽寫留在此手機上、語音訊息改用 Hermes，或反之亦然。", "zh-Hans": "语音消息会发送的词语，也就是 Hermes 读取的内容。在此选择另一个引擎，可让听写留在这部手机上、语音消息改用 Hermes，或反之亦然。"},
    "Theme, accent color & avatar shape": {"zh-Hant": "主題、強調色與頭像形狀", "zh-Hans": "主题、强调色与头像形状"},
    "This Hermes has no helper model slots.": {"zh-Hant": "這個 Hermes 沒有輔助模型欄位。", "zh-Hans": "这个 Hermes 没有辅助模型槽位。"},
    "This Hermes host plugin does not support /e2e/rotate yet. Your existing key remains active.": {"zh-Hant": "此 Hermes 主機外掛尚不支援 /e2e/rotate。你現有的金鑰仍有效。", "zh-Hans": "此 Hermes 主机插件尚不支持 /e2e/rotate。你现有的密钥仍有效。"},
    "This Hermes host plugin does not support removing pairings remotely yet.": {"zh-Hant": "此 Hermes 主機外掛尚不支援遠端移除配對。", "zh-Hans": "此 Hermes 主机插件尚不支持远程移除配对。"},
    "This Hermes host plugin does not support switching the main gateway yet.": {"zh-Hant": "此 Hermes 主機外掛尚不支援切換主要閘道器。", "zh-Hans": "此 Hermes 主机插件尚不支持切换主要网关。"},
    "This connector signs in with OAuth. Finish signing in from the Hermes dashboard.": {"zh-Hant": "這個連接器以 OAuth 登入。請從 Hermes 主控台完成登入。", "zh-Hans": "这个连接器以 OAuth 登录。请从 Hermes 控制台完成登录。"},
    "This is a local test notification from Conduit.": {"zh-Hant": "這是 Conduit 的本機測試通知。", "zh-Hans": "这是 Conduit 的本地测试通知。"},
    "This phone has no voice to read with. Install a text to speech engine in Android's settings.": {"zh-Hant": "這支手機沒有可用的朗讀聲音。請在 Android 設定中安裝文字轉語音引擎。", "zh-Hans": "这部手机没有可用的朗读声音。请在 Android 设置中安装文字转语音引擎。"},
    "This phone isn't watching shops: in Settings > Location, share in the background at Precise, and allow Conduit's location all the time, with Precise location on.": {"zh-Hant": "這支手機沒有在留意商店：在「設定」>「位置」中，在背景以「精確」模式分享，並允許 Conduit 隨時使用位置且開啟精確定位。", "zh-Hans": "这部手机没有在留意商店：在“设置”>“定位”中，在后台以“精确”模式共享，并允许 Conduit 始终使用位置且开启精确定位。"},
    "This phone isn't watching shops: your saved places use all the places Android lets Conduit watch. Remove one in Settings > Location to make room.": {"zh-Hant": "這支手機沒有在留意商店：你的已儲存地點已用滿 Android 允許 Conduit 留意的全部地點。請在「設定」>「位置」中移除一個地點來騰出名額。", "zh-Hans": "这部手机没有在留意商店：你的已保存地点已用满 Android 允许 Conduit 留意的全部地点。请在“设置”>“定位”中移除一个地点来腾出名额。"},
    "This phone's location history on the host is deleted and sharing turns off.": {"zh-Hant": "這支手機在主機上的位置歷史記錄將被刪除，分享也會關閉。", "zh-Hans": "这部手机在主机上的位置历史记录将被删除，共享也会关闭。"},
    "This phone's voice couldn't read that.": {"zh-Hant": "這支手機的聲音無法朗讀該內容。", "zh-Hans": "这部手机的声音无法朗读该内容。"},
    "This update asks for new capabilities:": {"zh-Hant": "本次更新要求新的功能權限：", "zh-Hans": "本次更新要求新的功能权限："},
    "Thought process": {"zh-Hant": "思考過程", "zh-Hans": "思考过程"},
    "Toggle %s": {"zh-Hant": "切換 %s", "zh-Hans": "切换 %s"},
    "Touch and hold a chat to pin it to the top.": {"zh-Hant": "長按聊天即可將它釘選到最上方。", "zh-Hans": "长按聊天即可将其置顶。"},
    "Track commitments, promises, deadlines, and yearly dates across chats.": {"zh-Hant": "追蹤跨聊天的承諾、約定、截止日期與年度日期。", "zh-Hans": "跟踪跨聊天的承诺、约定、截止日期与年度日期。"},
    "Try a different search or clear your category filter.": {"zh-Hant": "請改用不同的搜尋，或清除分類篩選。", "zh-Hans": "请改用不同的搜索，或清除分类筛选。"},
    "Try a different search term.": {"zh-Hant": "請試試不同的搜尋字詞。", "zh-Hans": "请试试不同的搜索词。"},
    "Try another filter or clear your search query.": {"zh-Hant": "請改用其他篩選，或清除搜尋查詢。", "zh-Hans": "请改用其他筛选，或清除搜索查询。"},
    "Try another filter or start a new chat.": {"zh-Hant": "請改用其他篩選，或開始新的聊天。", "zh-Hans": "请改用其他筛选，或开始新的聊天。"},
    "Turn off and delete": {"zh-Hant": "關閉並刪除", "zh-Hans": "关闭并删除"},
    "Turn off, keep it": {"zh-Hant": "關閉，保留資料", "zh-Hans": "关闭，保留数据"},
    "Turned off while Android Data Saver is on": {"zh-Hant": "Android 資料節省模式開啟時已關閉", "zh-Hans": "Android 流量节省模式开启时已关闭"},
    "UnifiedPush distributors": {"zh-Hant": "UnifiedPush 分發器", "zh-Hans": "UnifiedPush 分发器"},
    "UnifiedPush endpoint is registered and ready to deliver alerts.": {"zh-Hant": "UnifiedPush 端點已註冊，可傳送提醒。", "zh-Hans": "UnifiedPush 端点已注册，可投递提醒。"},
    "Unnamed device": {"zh-Hant": "未命名裝置", "zh-Hans": "未命名设备"},
    "Unpair": {"zh-Hant": "取消配對", "zh-Hans": "取消配对"},
    "Unpin chat": {"zh-Hant": "取消釘選聊天", "zh-Hans": "取消置顶聊天"},
    "Unpin message": {"zh-Hant": "取消釘選訊息", "zh-Hans": "取消置顶消息"},
    "Update %s?": {"zh-Hant": "要更新 %s 嗎？", "zh-Hans": "要更新 %s 吗？"},
    "Update failed (v%s)": {"zh-Hant": "更新失敗（v%s）", "zh-Hans": "更新失败（v%s）"},
    "Update ready! Version %s": {"zh-Hant": "更新已就緒！版本 %s", "zh-Hans": "更新已就绪！版本 %s"},
    "Use \"%s\"": {"zh-Hant": "使用「%s」", "zh-Hans": "使用“%s”"},
    "Use biometrics": {"zh-Hant": "使用生物辨識", "zh-Hans": "使用生物识别"},
    "Use token": {"zh-Hant": "使用權杖", "zh-Hans": "使用令牌"},
    "Vacation quiet spell": {"zh-Hant": "休假安靜期", "zh-Hans": "休假安静期"},
    "Version %s available": {"zh-Hant": "有可用版本 %s", "zh-Hans": "有可用版本 %s"},
    "Version %s is downloaded and verified. Enable \"Allow from this source\" for Conduit in Android settings to finish installing.": {"zh-Hant": "版本 %s 已下載並驗證。請在 Android 設定中為 Conduit 啟用「允許來自此來源」，以完成安裝。", "zh-Hans": "版本 %s 已下载并验证。请在 Android 设置中为 Conduit 启用“允许来自此来源”，以完成安装。"},
    "Version %s ready to install": {"zh-Hant": "版本 %s 已可安裝", "zh-Hans": "版本 %s 已可安装"},
    "Voice and dictation": {"zh-Hant": "語音與聽寫", "zh-Hans": "语音与听写"},
    "Wait for the reply to finish": {"zh-Hant": "等待回覆完成", "zh-Hans": "等待回复完成"},
    "Waiting for Wi-Fi to download automatically.": {"zh-Hant": "正在等待 Wi-Fi 以自動下載。", "zh-Hans": "正在等待 Wi-Fi 自动下载。"},
    "Waiting for distributor endpoint…": {"zh-Hant": "正在等待分發器端點…", "zh-Hans": "正在等待分发器端点…"},
    "Waiting for your UnifiedPush distributor to assign an endpoint. Direct Connection covers alerts meanwhile.": {"zh-Hant": "正在等待 UnifiedPush 分發器指派端點。在此期間，直接連線會處理提醒。", "zh-Hans": "正在等待 UnifiedPush 分发器分配端点。在此期间，直接连接会处理提醒。"},
    "Waiting for your input or approval": {"zh-Hant": "正在等待你的輸入或核准", "zh-Hans": "正在等待你的输入或批准"},
    "Walking past (Pulse Spots)": {"zh-Hant": "經過時（Pulse 地點）", "zh-Hans": "路过时（Pulse 地点）"},
    "Walking past notices shops near you only when Android lets Conduit use your location all the time. On the next screen, choose “Allow all the time” for location.": {"zh-Hant": "只有在 Android 允許 Conduit 隨時使用你的位置時，「經過時」才會注意到你附近的商店。在下一個畫面，請為位置選擇「一律允許」。", "zh-Hans": "只有在 Android 允许 Conduit 始终使用你的位置时，“路过时”才会注意到你附近的商店。在下一个界面，请为位置选择“始终允许”。"},
    "Watch for a few kinds of shop near you while sharing precise location in the background. Turning this off deletes the shops your gateway kept.": {"zh-Hant": "在背景以精確位置分享時，留意你附近的幾類商店。關閉此項會刪除閘道器保存的商店資料。", "zh-Hans": "在后台以精确定位共享时，留意你附近的几类商店。关闭此项会删除网关保存的商店数据。"},
    "Weight, body fat, height, lean body mass": {"zh-Hant": "體重、體脂、身高、瘦體重", "zh-Hans": "体重、体脂、身高、瘦体重"},
    "What Pulse reads & remembers": {"zh-Hant": "Pulse 讀取與記住的內容", "zh-Hans": "Pulse 读取与记住的内容"},
    "What are you working on?": {"zh-Hant": "你正在處理什麼？", "zh-Hans": "你正在处理什么？"},
    "What you log: energy, water, caffeine, protein, carbohydrates, fat": {"zh-Hant": "你記錄的內容：能量、水分、咖啡因、蛋白質、碳水化合物、脂肪", "zh-Hans": "你记录的内容：能量、水、咖啡因、蛋白质、碳水化合物、脂肪"},
    "When this is on, other Hermes profiles on %s that are paired with this phone can read your health data.": {"zh-Hant": "開啟後，在 %s 上與這支手機配對的其他 Hermes 設定檔就能讀取你的健康資料。", "zh-Hans": "开启后，在 %s 上与这部手机配对的其他 Hermes 配置文件就能读取你的健康数据。"},
    "When this is on, other Hermes profiles on %s that are paired with this phone can read your location and ask for a fresh one. Place rules stay with %s.": {"zh-Hant": "開啟後，在 %s 上與這支手機配對的其他 Hermes 設定檔就能讀取你的位置並要求取得最新位置。地點規則仍歸 %s 所有。", "zh-Hans": "开启后，在 %s 上与这部手机配对的其他 Hermes 配置文件就能读取你的位置并要求获取最新位置。地点规则仍归 %s 所有。"},
    "Why wasn't this useful?": {"zh-Hant": "為什麼這則內容沒有幫助？", "zh-Hans": "为什么这条内容没有帮助？"},
    "With %s": {"zh-Hant": "與 %s 一起", "zh-Hans": "与 %s 一起"},
    "Workspace files": {"zh-Hant": "工作區檔案", "zh-Hans": "工作区文件"},
    "Write your message…": {"zh-Hant": "寫下你的訊息…", "zh-Hans": "写下你的消息…"},
    "Write-only secrets": {"zh-Hant": "唯寫密鑰", "zh-Hans": "只写密钥"},
    "You have what you need": {"zh-Hant": "你已有需要的東西", "zh-Hans": "你已有需要的一切"},
    "You're on the latest version": {"zh-Hant": "你已使用最新版本", "zh-Hans": "你已是最新版本"},
    "Your agents: %s": {"zh-Hant": "你的代理程式：%s", "zh-Hans": "你的代理：%s"},
    "Your position as your phone measures it, and distances to your saved places.": {"zh-Hant": "你手機量測的位置，以及到已儲存地點的距離。", "zh-Hans": "你的手机测量的位置，以及到已保存地点的距离。"},
    "Your reports, your morning brief, and follow-ups on what Hermes promised to check land here.": {"zh-Hant": "你的報告、晨間簡報，以及 Hermes 承諾要檢查事項的後續內容，都會出現在這裡。", "zh-Hans": "你的报告、晨间简报，以及 Hermes 承诺要检查事项的后续内容，都会出现在这里。"},
    "Your speech server last asked for words at %s. It's pointed here.": {"zh-Hant": "你的語音伺服器上次在此要求字詞：%s。它已指向這裡。", "zh-Hans": "你的语音服务器上次在此要求词语：%s。它已指向这里。"},
    "check your connection.": {"zh-Hant": "請檢查你的連線。", "zh-Hans": "请检查你的连接。"},
    "code": {"zh-Hant": "代碼", "zh-Hans": "代码"},
    "https://hermes.example.com or http://100.x.y.z:9119": {"zh-Hant": "https://hermes.example.com 或 http://100.x.y.z:9119", "zh-Hans": "https://hermes.example.com 或 http://100.x.y.z:9119"},
    "in %s days": {"zh-Hant": "%s 天後", "zh-Hans": "%s 天后"},
    "in a moment": {"zh-Hant": "稍後", "zh-Hans": "稍后"},
    "just now": {"zh-Hant": "剛剛", "zh-Hans": "刚刚"},
    "the host": {"zh-Hant": "主機", "zh-Hans": "主机"},
    "this device": {"zh-Hant": "這台裝置", "zh-Hans": "这台设备"},
    "this host": {"zh-Hant": "這台主機", "zh-Hans": "这台主机"},
    "today": {"zh-Hant": "今天", "zh-Hans": "今天"},
    "tomorrow": {"zh-Hant": "明天", "zh-Hans": "明天"},
    "try again.": {"zh-Hant": "請再試一次。", "zh-Hans": "请重试。"},
    "v%s": {"zh-Hant": "v%s", "zh-Hans": "v%s"},
    "yesterday": {"zh-Hant": "昨天", "zh-Hans": "昨天"},
    "your Hermes host": {"zh-Hant": "你的 Hermes 主機", "zh-Hans": "你的 Hermes 主机"},
    # iOS's zh-Hans drops the leading separator space this fragment is appended with.
    " · board default": {"zh-Hant": " · 看板預設", "zh-Hans": " · 看板默认"},
    "Sign in with browser": {"zh-Hant": "使用瀏覽器登入", "zh-Hans": "使用浏览器登录"},
    "Browser sign-in": {"zh-Hant": "瀏覽器登入", "zh-Hans": "浏览器登录"},
    "Conduit opens your browser to sign in. After you finish there, come back here and Conduit will connect.": {"zh-Hant": "Conduit 會開啟你的瀏覽器讓你登入。完成後回到這裡，Conduit 就會連線。", "zh-Hans": "Conduit 会打开你的浏览器让你登录。完成后回到这里，Conduit 就会连接。"},
    "This dashboard's sign-in is from an older Hermes that Conduit cannot open in a browser yet. Update Hermes, then try again.": {"zh-Hant": "這個主控台的登入方式來自較舊的 Hermes，Conduit 目前還無法用瀏覽器開啟。請更新 Hermes 後再試一次。", "zh-Hans": "这个控制台的登录方式来自较旧的 Hermes，Conduit 目前还无法用浏览器打开。请更新 Hermes 后再试一次。"},
    "Waiting for the browser…": {"zh-Hant": "正在等待瀏覽器…", "zh-Hans": "正在等待浏览器…"},
    "Finishing sign-in…": {"zh-Hant": "正在完成登入…", "zh-Hans": "正在完成登录…"},
    "Cancel browser sign-in": {"zh-Hant": "取消瀏覽器登入", "zh-Hans": "取消浏览器登录"},
    "Browser sign-in was cancelled.": {"zh-Hant": "瀏覽器登入已取消。", "zh-Hans": "浏览器登录已取消。"},
    "Browser sign-in timed out. Try again.": {"zh-Hant": "瀏覽器登入逾時，請再試一次。", "zh-Hans": "浏览器登录超时，请再试一次。"},
    "Browser sign-in failed. Try again.": {"zh-Hant": "瀏覽器登入失敗，請再試一次。", "zh-Hans": "浏览器登录失败，请再试一次。"},
    "The identity provider did not complete sign-in.": {"zh-Hant": "身分供應商沒有完成登入。", "zh-Hans": "身份提供方没有完成登录。"},
    "No browser is available to sign in with.": {"zh-Hant": "沒有可用的瀏覽器可以登入。", "zh-Hans": "没有可用的浏览器可以登录。"},
    "Your sign-in expired. Sign in again.": {"zh-Hant": "你的登入已過期，請重新登入。", "zh-Hans": "你的登录已过期，请重新登录。"},
    "This dashboard offers no sign-in Conduit can use.": {"zh-Hant": "這個主控台沒有提供 Conduit 可以使用的登入方式。", "zh-Hans": "这个控制台没有提供 Conduit 可以使用的登录方式。"},
    "The dashboard answered unexpectedly. Try again.": {"zh-Hant": "主控台的回應出乎預期，請再試一次。", "zh-Hans": "控制台的响应出乎意料，请再试一次。"},
    "This dashboard asks for sign-in through its sign-in service, which Conduit cannot open yet.": {"zh-Hant": "這個主控台要求透過其登入服務登入，Conduit 目前還無法開啟。", "zh-Hans": "这个控制台要求通过其登录服务登录，Conduit 目前还无法打开。"},
    "This dashboard sits behind Cloudflare Access. Sign in through its sign-in page here, and Conduit will keep the session on this device.": {"zh-Hant": "這個主控台位於 Cloudflare Access 後方。請在這裡透過其登入頁面登入，Conduit 會把這次登入保留在這台裝置上。", "zh-Hans": "这个控制台位于 Cloudflare Access 后面。请在这里通过其登录页面登录，Conduit 会把这次登录保留在这台设备上。"},
    "Sign in through Cloudflare": {"zh-Hant": "透過 Cloudflare 登入", "zh-Hans": "通过 Cloudflare 登录"},
    "Cloudflare Access sign-in": {"zh-Hant": "Cloudflare Access 登入", "zh-Hans": "Cloudflare Access 登录"},
    "Sign in with the account your Cloudflare Access policy allows.": {"zh-Hant": "請使用你的 Cloudflare Access 政策允許的帳號登入。", "zh-Hans": "请使用你的 Cloudflare Access 策略允许的账号登录。"},
    "I've finished signing in": {"zh-Hant": "我已完成登入", "zh-Hans": "我已完成登录"},
    "The sign-in page could not be loaded.": {"zh-Hant": "無法載入登入頁面。", "zh-Hans": "无法加载登录页面。"},
    "Cloudflare sign-in did not complete. Try again.": {"zh-Hant": "Cloudflare 登入沒有完成，請再試一次。", "zh-Hans": "Cloudflare 登录没有完成，请重试。"},
    "App updates": {"zh-Hant": "應用程式更新", "zh-Hans": "应用更新"},
    "A downloaded app update is ready to install.": {"zh-Hant": "已下載的應用程式更新可以安裝了。", "zh-Hans": "已下载的应用更新可以安装了。"},
    "Conduit is downloading its update.": {"zh-Hant": "Conduit 正在下載更新。", "zh-Hans": "Conduit 正在下载更新。"},
    "Version %s is ready to install": {"zh-Hant": "版本 %s 可以安裝了", "zh-Hans": "版本 %s 可以安装了"},
    "Tap to install the update.": {"zh-Hant": "點按即可安裝更新。", "zh-Hans": "点按即可安装更新。"},
    "Waiting for unmetered Wi-Fi to download automatically.": {"zh-Hant": "正在等待未計量 Wi-Fi 以自動下載。", "zh-Hans": "正在等待未计量 Wi-Fi 自动下载。"},
    "Wait for unmetered Wi-Fi before downloading updates automatically": {"zh-Hant": "自動下載更新前等待未計量 Wi-Fi", "zh-Hans": "自动下载更新前等待未计量 Wi-Fi"},
    "Downloaded update file is missing or empty.": {"zh-Hant": "已下載的更新檔案遺失或為空。", "zh-Hans": "已下载的更新文件丢失或为空。"},
    "Downloaded file is not a valid Android package.": {"zh-Hant": "已下載的檔案不是有效的 Android 套件。", "zh-Hans": "已下载的文件不是有效的 Android 安装包。"},
    "Update package ID does not match Conduit.": {"zh-Hant": "更新套件 ID 與 Conduit 不符。", "zh-Hans": "更新包 ID 与 Conduit 不符。"},
    "Downloaded APK has an older version code than the installed app.": {"zh-Hant": "已下載 APK 的版本代碼低於目前已安裝的應用程式。", "zh-Hans": "已下载 APK 的版本号低于当前已安装的应用。"},
    "Update download failed.": {"zh-Hant": "更新下載失敗。", "zh-Hans": "更新下载失败。"},
    "Could not open Android's package installer.": {"zh-Hant": "無法開啟 Android 套件安裝程式。", "zh-Hans": "无法打开 Android 软件包安装程序。"},
    "GitHub rate limit reached. Try again later.": {"zh-Hant": "已達 GitHub 速率上限，請稍後再試。", "zh-Hans": "已达到 GitHub 速率限制，请稍后再试。"},
    "GitHub returned HTTP %s": {"zh-Hant": "GitHub 回傳 HTTP %s", "zh-Hans": "GitHub 返回 HTTP %s"},
    "Could not reach GitHub": {"zh-Hant": "無法連線至 GitHub", "zh-Hans": "无法连接到 GitHub"},
    "Could not download checksums file (HTTP %s)": {"zh-Hant": "無法下載校驗和檔案（HTTP %s）", "zh-Hans": "无法下载校验和文件（HTTP %s）"},
    "Checksum for %s missing from %s": {"zh-Hant": "%s 的校驗和未出現在 %s 中", "zh-Hans": "%s 的校验和未出现在 %s 中"},
    "Release checksum mismatch between GitHub metadata and checksums file": {"zh-Hant": "GitHub 中繼資料與校驗和檔案的發行版校驗和不符", "zh-Hans": "GitHub 元数据与校验和文件的发布校验和不匹配"},
    "Could not create updates cache directory": {"zh-Hant": "無法建立更新快取目錄", "zh-Hans": "无法创建更新缓存目录"},
    "APK download failed (HTTP %s)": {"zh-Hant": "APK 下載失敗（HTTP %s）", "zh-Hans": "APK 下载失败（HTTP %s）"},
    "Blocked redirect to untrusted host while downloading update": {"zh-Hant": "下載更新時已封鎖重新導向至不受信任的主機", "zh-Hans": "下载更新时已拦截重定向到不受信任的主机"},
    "Empty download body": {"zh-Hant": "下載內容為空", "zh-Hans": "下载内容为空"},
    "Downloaded APK is empty": {"zh-Hant": "已下載的 APK 為空", "zh-Hans": "已下载的 APK 为空"},
    "Downloaded APK failed SHA-256 integrity verification": {"zh-Hant": "已下載的 APK 未通過 SHA-256 完整性驗證", "zh-Hans": "已下载的 APK 未通过 SHA-256 完整性校验"},
    "Blocked untrusted update URL": {"zh-Hant": "已封鎖不受信任的更新網址", "zh-Hans": "已拦截不受信任的更新网址"},
    "Direct Connection also covers approvals, questions, Pulse, workstream waits and finished replies. It checks your Hermes host periodically, so a finished reply found in the background can take a few minutes to appear.": {"zh-Hant": "直接連線也會涵蓋核准、問題、Pulse、工作流程等待與已完成的回覆。它會定期檢查你的 Hermes 主機，因此在背景找到的已完成回覆可能需要幾分鐘才會出現。", "zh-Hans": "直接连接也会涵盖批准、问题、Pulse、工作流等待与已完成的回复。它会定期检查你的 Hermes 主机，因此在背景找到的已完成回复可能需要几分钟才会出现。"},
    "Show chat preview in session list": {"zh-Hant": "在工作階段清單顯示聊天預覽", "zh-Hans": "在会话列表显示聊天预览"},
    "Each chat shows its newest message under its name. Turn this off for a plainer list with only names and times.": {"zh-Hant": "每個聊天都會在名稱下方顯示最新一則訊息。關閉後，清單只顯示名稱與時間，版面更簡潔。", "zh-Hans": "每个聊天都会在名称下方显示最新一条消息。关闭后，列表只显示名称与时间，版面更简洁。"},
    "%s's speaking voice": {"zh-Hant": "%s 的說話聲音", "zh-Hans": "%s 的说话声音"},
    "Couldn't load the speaking voice from Hermes. Check the connection and try again.": {"zh-Hant": "無法從 Hermes 載入說話聲音。請檢查連線後再試一次。", "zh-Hans": "无法从 Hermes 加载说话声音。请检查连接后重试。"},
    "Couldn't save the speaking voice. The previous voice is still in use.": {"zh-Hant": "無法儲存說話聲音。先前的聲音仍在使用中。", "zh-Hans": "无法保存说话声音。之前的声音仍在使用中。"},
    "Female · Japan": {"zh-Hant": "女性 · 日本", "zh-Hans": "女性 · 日本"},
    "Female · Korea": {"zh-Hant": "女性 · 韓國", "zh-Hans": "女性 · 韩国"},
    "Female · Mainland China": {"zh-Hant": "女性 · 中國大陸", "zh-Hans": "女性 · 中国大陆"},
    "Female · Taiwan": {"zh-Hant": "女性 · 台灣", "zh-Hans": "女性 · 台湾"},
    "Female · United Kingdom": {"zh-Hant": "女性 · 英國", "zh-Hans": "女性 · 英国"},
    "Female · United States": {"zh-Hant": "女性 · 美國", "zh-Hans": "女性 · 美国"},
    "Hermes is using a voice that isn't in this list: %s.": {"zh-Hant": "Hermes 使用的聲音不在此清單中：%s。", "zh-Hans": "Hermes 使用的声音不在此列表中：%s。"},
    "Male · Mainland China": {"zh-Hant": "男性 · 中國大陸", "zh-Hans": "男性 · 中国大陆"},
    "Male · Taiwan": {"zh-Hant": "男性 · 台灣", "zh-Hans": "男性 · 台湾"},
    "Male · United States": {"zh-Hant": "男性 · 美國", "zh-Hans": "男性 · 美国"},
    "The default profile's speaking voice": {"zh-Hant": "預設設定檔的說話聲音", "zh-Hans": "默认配置文件的说话声音"},
    "The voice your Hermes server uses to speak replies and read them aloud. When replies are spoken on this phone instead, Android's own voice is used and this has no effect.": {"zh-Hant": "你的 Hermes 伺服器用來發聲及朗讀回覆的聲音。當改用此手機發聲時，會使用 Android 本身的聲音，此設定不影響該聲音。", "zh-Hans": "你的 Hermes 服务器用来发声及朗读回复的声音。当改用这部手机发声时，会使用 Android 本身的声音，此设置不影响该声音。"},
    "This bot hasn't saved a speaking voice, so Hermes' default voice is in force. Picking one saves it for this bot.": {"zh-Hant": "此機器人尚未儲存說話聲音，因此使用 Hermes 的預設聲音。選擇一個即可為此機器人儲存。", "zh-Hans": "此机器人尚未保存说话声音，因此使用 Hermes 的默认声音。选择一个即可为此机器人保存。"},
    "This profile uses %s (%s) to speak, not Edge. Edge voices can't be picked until the speech provider is changed on Hermes.": {"zh-Hant": "此設定檔使用 %s（%s）發聲，而非 Edge。在 Hermes 變更語音供應商之前，無法選擇 Edge 聲音。", "zh-Hans": "此配置文件使用 %s（%s）发声，而非 Edge。在 Hermes 更改语音供应商之前，无法选择 Edge 声音。"},
    "This profile uses the %s speech provider, not Edge. Edge voices can't be picked until the speech provider is changed on Hermes.": {"zh-Hant": "此設定檔使用 %s 語音供應商，而非 Edge。在 Hermes 變更語音供應商之前，無法選擇 Edge 聲音。", "zh-Hans": "此配置文件使用 %s 语音供应商，而非 Edge。在 Hermes 更改语音供应商之前，无法选择 Edge 声音。"},
    "This sets the Hermes speaking voice for profile %s. Other bots keep their own.": {"zh-Hant": "此設定會將 Hermes 說話聲音設為設定檔 %s 的聲音。其他機器人維持各自的設定。", "zh-Hans": "此设置会将 Hermes 说话声音设为配置文件 %s 的声音。其他机器人维持各自的设置。"},
    "This sets the Hermes speaking voice for the default profile. Other bots keep their own.": {"zh-Hant": "此設定會將 Hermes 說話聲音設為預設設定檔的聲音。其他機器人維持各自的設定。", "zh-Hans": "此设置会将 Hermes 说话声音设为默认配置文件的声音。其他机器人维持各自的设置。"},
    "Hermes voice": {"zh-Hant": "Hermes 的聲音", "zh-Hans": "Hermes 的声音"},
    "This applies when Hermes speaks replies. Choose Hermes above to change this voice.": {"zh-Hant": "當 Hermes 發聲回覆時，此設定才會生效。請在上方選擇 Hermes 以變更此聲音。", "zh-Hans": "当 Hermes 发声回复时，此设置才会生效。请在上方选择 Hermes 以更改此声音。"},
    "Voice saved, but the preview couldn't play.": {"zh-Hant": "聲音已儲存，但預覽無法播放。", "zh-Hans": "声音已保存，但预览无法播放。"},
    "Hear a sample": {"zh-Hant": "聽範例", "zh-Hans": "听示例"},
    "The chat changed while it was compressing. Try again.": {"es": "El chat cambió mientras se comprimía. Vuelve a intentarlo.", "zh-Hant": "壓縮期間聊天內容有變動。請再試一次。", "zh-Hans": "压缩期间聊天内容有变动。请再试一次。"},
}

def unxml_text(text):
    """Undo xml_text() on the text content of a generated <string> element."""
    if not (text.startswith('"') and text.endswith('"')): return text
    text = text[1:-1]
    escapes = {'n': '\n', 't': '\t', '"': '"', '\\': '\\'}
    out = []
    i = 0
    while i < len(text):
        if text[i] == '\\' and i + 1 < len(text):
            out.append(escapes.get(text[i + 1], '\\' + text[i + 1]))
            i += 2
        else:
            out.append(text[i]); i += 1
    return ''.join(out)

def read_l10n_entries(folder):
    path = os.path.join(RES, folder, 'l10n_strings.xml')
    if not os.path.exists(path): return {}
    root = ET.parse(path).getroot()
    return {e.get('name'): unxml_text(e.text or '') for e in root.findall('string')}

def preserved_entries(used_patterns, existing_default_entries, existing_locale_entries, catalog):
    """Find Android-used keys that the iOS catalogs dropped but still exist in the
    current generated XML, so gen keeps them instead of silently deleting them.

    used_patterns: every pattern found in Android sources.
    existing_default_entries: resource name -> text from values/l10n_strings.xml.
    existing_locale_entries: folder -> (resource name -> text) for locale files.
    catalog: iOS catalog keyed by normalized pattern.
    Returns (entries_to_add, kept_report), where entries_to_add maps 'values' and
    locale folders to their entries to merge, and kept_report is sorted
    (resource name, English pattern) pairs.
    """
    dropped = {res_name(p): p for p in used_patterns if p not in catalog}
    kept = {}
    for name in existing_default_entries:
        pattern = dropped.get(name) or dropped.get(name.rsplit('_', 1)[0])
        if pattern is not None: kept[name] = pattern
    entries = {'values': {n: existing_default_entries[n] for n in kept}}
    for folder, locale_entries in existing_locale_entries.items():
        preserved = {n: locale_entries[n] for n in kept if n in locale_entries}
        if preserved: entries[folder] = preserved
    return entries, sorted((n, kept[n]) for n in kept)

def cmd_gen(cat):
    for _p, _t in OVERRIDES.items():
        if _p in cat: cat[_p][1].update(_t)
        else:
            # Android-only wording (no iOS catalog entry): synthesize one,
            # English pattern plus the languages OVERRIDES translates.
            entry = {'en': _p}; entry.update(_t)
            cat[catalog.norm(_p)] = (_p, entry)
    existing_default = read_l10n_entries('values')
    existing_locales = {folder: read_l10n_entries(folder) for folder in FOLDER.values()}
    used = {}
    all_used = set()
    for f in kt_files():
        src = open(f).read()
        for lit in ktlex.lex(src):
            p = pattern_of(lit)
            if p:
                all_used.add(p)
                if p in cat: used[p] = True
        for p in tr_patterns(src):
            all_used.add(p)
            if p in cat: used[p] = True
    entries_to_add, kept_report = preserved_entries(all_used, existing_default, existing_locales, cat)
    names = {p: res_name(p) for p in used}
    assert len(set(names.values())) == len(names), 'resource name collision'
    def to_android(t):   # iOS specifiers -> %s / %1$s
        return re.sub(r'%(\d+\$)?(?:@|lld|ld|d|u|lu)', lambda m: '%' + (m.group(1) or '') + 's', t)
    def write(folder, entries):
        d = os.path.join(RES, folder); os.makedirs(d, exist_ok=True)
        lines = ['<?xml version="1.0" encoding="utf-8"?>',
                 '<!-- Generated by tools/l10n/l10n.py from the iOS String Catalogs. Do not edit by hand. -->',
                 '<resources>']
        for name, text in sorted(entries.items()):
            lines.append('    <string name="%s" formatted="false">%s</string>' % (name, xml_text(text)))
        lines.append('</resources>\n')
        open(os.path.join(d, 'l10n_strings.xml'), 'w').write('\n'.join(lines))
    def is_plural(p): return isinstance(cat[p][1].get('en'), dict)
    def forms(p, lang):
        v = cat[p][1].get(lang)
        if v is None: return {}
        return v if isinstance(v, dict) else {'other': v}
    dflt = {}
    for p in used:
        if is_plural(p):
            for c, t in forms(p, 'en').items(): dflt['%s_%s' % (names[p], c)] = to_android(t)
            dflt.setdefault('%s_other' % names[p], p)
        else:
            en_val = cat[p][1].get('en')
            dflt[names[p]] = to_android(en_val) if isinstance(en_val, str) else p
    per_lang = {}
    dropped = []
    for lang, folder in FOLDER.items():
        e = {}
        for p in used:
            for c, t in forms(p, lang).items():
                val = to_android(t)
                ok = ph_count(val) <= ph_count(p) if is_plural(p) else ph_count(val) == ph_count(p)
                if not ok: dropped.append((lang, p)); continue
                e[('%s_%s' % (names[p], c)) if is_plural(p) else names[p]] = val
        per_lang[folder] = e
    for folder, entries in entries_to_add.items():
        target = dflt if folder == 'values' else per_lang[folder]
        for name, text in entries.items():
            target.setdefault(name, text)
    # Plural categories some languages have (few/many) but English doesn't
    # still need a default-locale entry, or release lint fails them as
    # ExtraTranslation. The default text is the English "other" form;
    # English plural rules only ever select one/other.
    for e in per_lang.values():
        for key in e:
            if key not in dflt:
                base = key.rsplit('_', 1)[0]
                dflt[key] = dflt.get(base + '_other') or dflt.get(base) or key
    write('values', dflt)
    for folder, e in per_lang.items():
        write(folder, e)
    # locales for Android 13+ system settings, and keep the generated names from being shrunk
    os.makedirs(os.path.join(RES, 'xml'), exist_ok=True)
    tags = ['en', 'de', 'es', 'fr', 'id', 'it', 'ja', 'ko', 'pl', 'pt-BR', 'ru', 'tr', 'zh-Hans', 'zh-Hant']
    open(os.path.join(RES, 'xml/locales_config.xml'), 'w').write(
        '<?xml version="1.0" encoding="utf-8"?>\n<locale-config xmlns:android="http://schemas.android.com/apk/res/android">\n'
        + ''.join('    <locale android:name="%s" />\n' % t for t in tags) + '</locale-config>\n')
    os.makedirs(os.path.join(RES, 'raw'), exist_ok=True)
    open(os.path.join(RES, 'raw/keep_l10n.xml'), 'w').write(
        '<?xml version="1.0" encoding="utf-8"?>\n<resources xmlns:tools="http://schemas.android.com/tools"\n'
        '    tools:keep="@string/l_*" />\n')
    summary = 'strings: %d languages: %d dropped (placeholder mismatch): %d' % (len(used), len(FOLDER), len(dropped))
    if kept_report: summary += ' · kept: %d' % len(kept_report)
    print(summary)
    for d in dropped[:10]: print('  dropped', d)
    for name, pattern in kept_report:
        print('kept (iOS catalog dropped this key): %s = %s' % (name, pattern))
    return used

def cmd_report(cat, used):
    """Words in the UI the iOS catalogs don't have (or that we left alone)."""
    miss = {}
    for f in kt_files():
        if f.endswith(SKIP_FILES[:-2]) and not f.endswith('ProfileSettings.kt'): continue
        src = open(f).read()
        for lit in ktlex.lex(src):
            p = pattern_of(lit)
            if p is None or p in cat: continue
            if not re.search(r'[A-Za-z]{3,}.* [A-Za-z]|^[A-Z][a-z]{3,}', p): continue
            pre = src[max(0, lit.start - 40):lit.start].rstrip()
            if not re.search(r'(Text\(|\b(?:text|title|label|placeholder|subtitle|contentDescription|description|hint|message|help|detail)\s*=|[A-Z]\w*\()$', pre): continue
            miss.setdefault(os.path.relpath(f, SRC), []).append(p)
    stale = {}
    for f in kt_files('ui'):
        src = open(f).read()
        for lit in ktlex.lex(src):
            p_ = pattern_of(lit)
            if p_ is None or p_ not in cat: continue
            if re.search(r'\btrf?\(\s*$', src[max(0, lit.start - 12):lit.start]): continue
            if stale_scope(src, lit.start):
                stale.setdefault(os.path.relpath(f, SRC), []).append(p_)
    out = ['# Localization status', '',
           'Generated by `python3 tools/l10n/l10n.py gen --ios <hermes-conduit>`; see the PR that added App language.', '',
           '## Not translated: the iOS catalogs have no entry', '',
           'Shown in English in every language until iOS has a translation to copy (port, don\'t invent).', '']
    for f, ps in sorted(miss.items()):
        out.append('### `%s`' % f)
        out += ['- ' + p.replace('\n', ' ') for p in dict.fromkeys(ps)]
        out.append('')
    out += ['## Translated in the catalogs but built once at launch', '',
            'These sit in top-level `val`s, objects or enum entries, which are built once, so a language pick would not',
            'reach them. Wrap them where they are drawn (`Text(tr(item.title))`) or turn the `val` into a `get()`.', '']
    for f, ps in sorted(stale.items()):
        out.append('### `%s`' % f)
        out += ['- ' + x.replace('\n', ' ') for x in dict.fromkeys(ps)]
        out.append('')
    open(os.path.join(ROOT, 'docs/superpowers/L10N-untranslated.md'), 'w').write('\n'.join(out))
    print('untranslated listed:', sum(len(set(v)) for v in miss.values()))

if __name__ == '__main__':
    ap = argparse.ArgumentParser(); ap.add_argument('mode', choices=['wrap', 'gen', 'rest']); ap.add_argument('--ios', required=True)
    a = ap.parse_args()
    cat = {k: v for k, v in catalog.load(a.ios).items()}
    if a.mode == 'wrap': cmd_wrap(cat)
    elif a.mode == 'rest': cmd_rest(cat)
    else: cmd_report(cat, cmd_gen(cat))
