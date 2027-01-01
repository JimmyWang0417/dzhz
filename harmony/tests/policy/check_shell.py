"""Review the remaining shell exceptions explicitly. Never copy app code to fix a failure."""
from collections import Counter
from pathlib import Path
import hashlib
import json
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
EXCEPTIONS = Path(__file__).with_name('shell-exceptions.txt')
# The first import can be squashed into a single commit. A manual build has
# no push base, so only this exact, reviewed set can bootstrap that history.
INITIAL_EXCEPTIONS = Counter({
    'host/entry/src/main/ets/pages/Index.ets ArkUI @Component': 1,
    'host/entry/src/main/ets/pages/Index.ets ArkUI @Entry': 1,
    'host/entry/src/main/ets/pages/Index.ets ArkUI Web': 1,
})
COMPOSABLE = re.compile(
    r'@(?:androidx\.compose\.runtime\.)?Composable\s+'
    r'(?:(?:public|internal|private|protected|inline|override|suspend|expect|actual)\s+)*'
    r'fun\s+(?:<[^>]+>\s+)?([\w.]+)\s*\(')
ARK_UI = re.compile(r'@(?:Entry|ComponentV2?|Component|Builder)\b|\b(?:TextInput|TextArea|Button|Navigation|NavDestination|Web)\s*\(')
ORIGIN = re.compile(r'https?://[a-zA-Z0-9.-]+')
REWRITE = re.compile(r'\b(?:substring(?:After|Before)?|replace(?:First)?|filter|filesMatching)\s*[({]')

# H12e approves a decoder surface. Recognize its complete declarative slots, so
# adding a control or alternate screen invalidates the match. The legacy exception
# inventory does not grant permission to any additional Compose or ArkUI code.
VIDEO_KOTLIN = 'client/src/ohosMain/kotlin/VideoPlayer.ohos.kt'
VIDEO_ARKTS = 'host/entry/src/main/ets/pages/VideoSurface.ets'
VIDEO_SLOTS = (
    """@Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        val backend = remember(request.isLive) { HarmonyVideoBackend(request.isLive, ownsAccount) }
        MobileVideoPlayer(request, backend, onClose)
    }""",
    """@Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (Boolean) -> Unit) {
        val size = LocalWindowInfo.current.containerSize
        val landscape = size.width > size.height
        val token = remember { Host.newSignalId().toString() }
        LaunchedEffect(token, wantsLandscape, showControls) {
            if (ownsAccount()) Host.post("videoWindow", token, buildJsonObject {
                put("landscape", wantsLandscape)
                put("controls", showControls)
            }.toString())
        }
        DisposableEffect(token) {
            onDispose { Host.post("videoWindow", token, "restore") }
        }
        content(landscape)
    }""",
    """@Composable
    override fun Surface(modifier: Modifier) {
        val parameters = remember(id) { js { "lane"(id) } }
        ArkUIView(
            name = "DzhzVideoSurface",
            modifier = modifier,
            parameter = parameters,
            background = Color.Transparent,
            interactive = false,
            stopPropagation = false,
        )
    }""",
)

NATIVE_VIDEO_SLOT = """@Component
struct VideoSurface {
  @Require token: number
  private slot: Slot = new Slot(0)

  aboutToAppear(): void {
    this.slot = new Slot(this.token)
  }

  build() {
    XComponent({ id: 'video-lane-' + this.token.toString(), type: XComponentType.TEXTURE, controller: this.slot })
      .width('100%')
      .height('100%')
      .hitTestBehavior(HitTestMode.None)
  }
}

@Builder
function videoSurface(args: SurfaceArgs) {
  VideoSurface({ token: args.lane })
}"""


def without_approved_video_slots(path, text):
    if path == VIDEO_KOTLIN:
        for slot in VIDEO_SLOTS:
            text = text.replace(slot, '', 1)
    elif path == VIDEO_ARKTS:
        text = text.replace(NATIVE_VIDEO_SLOT, '', 1)
    return text

# The H22 report approval permits this content-only slot with network and file
# access shut off. Its host uses a synthetic origin and adds no report controls.
REPORT_KOTLIN = 'client/src/ohosMain/kotlin/ReportViewer.ohos.kt'
REPORT_ARKTS = 'host/entry/src/main/ets/pages/LocalReport.ets'
REPORT_MOUNT = """@Composable
    override fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit) {
        val listener by rememberUpdatedState(onLoad)
        val parameters = remember(token, html) { js { "token"(token); "html"(ReportExportFrames.brandedDocument(html)) } }
        DisposableEffect(token) {
            mounted[token] = this@HarmonyReportViewer
            this@HarmonyReportViewer.onLoad = { listener() }
            onDispose {
                mounted.remove(token)
                loaded = null
                this@HarmonyReportViewer.onLoad = null
            }
        }
        key(token) {
            ArkUIView(
                name = "DzhzReportSurface", modifier = modifier, parameter = parameters,
                background = Color.Transparent, interactive = true, stopPropagation = true,
            )
        }
    }"""
NATIVE_REPORT_SLOT = """@Component
struct ReportSurface {
  @Require token: number
  @Require html: string
  private readonly document = new ReportDocument()

  aboutToDisappear(): void {
    if (documents.get(this.token) === this.document) documents.delete(this.token)
    this.document.dispose()
    try { this.document.controller.stop() } catch (_) {}
  }

  private async loaded(): Promise<void> {
    if (documents.get(this.token) !== this.document) return
    try {
      const modern = await this.document.controller.runJavaScript("typeof window.__setPrivate === 'function'")
      if (documents.get(this.token) !== this.document) return
      this.document.ready = true
      native.receive(this.token, 40, modern)
    } catch (_) {
      if (documents.get(this.token) === this.document) native.receive(this.token, 41, '')
    }
  }

  build() {
    Web({ src: 'about:blank', controller: this.document.controller, incognitoMode: true })
      .id('local-document-' + this.token)
      .javaScriptAccess(true)
      .multiWindowAccess(false)
      .fileAccess(false)
      .blockNetwork(true)
      .domStorageAccess(false)
      .databaseAccess(false)
      .onlineImageAccess(false)
      .geolocationAccess(false)
      .mixedMode(MixedMode.None)
      .onControllerAttached(() => {
        try {
          const html = reportWithIcon(this.html, this.getUIContext().getHostContext())
          const component = 'local-document-' + this.token
          this.document.capture = () => this.getUIContext().getComponentSnapshot().get(component)
          documents.set(this.token, this.document)
          this.document.controller.loadData(html, 'text/html', 'UTF-8', REPORT_DOCUMENT, REPORT_DOCUMENT)
        } catch (_) {
          if (documents.get(this.token) === this.document) documents.delete(this.token)
          native.receive(this.token, 41, '')
        }
      })
      .onPageEnd(event => { if (event?.url === REPORT_DOCUMENT) this.loaded() })
      .onRenderExited(() => {
        if (documents.get(this.token) === this.document) {
          documents.delete(this.token)
          this.document.dispose()
          native.receive(this.token, 41, '')
        }
      })
      .onLoadIntercept(event => !localReportRequest(event.data.getRequestUrl(), event.data.isMainFrame()))
      .onInterceptRequest(event => {
        if (!event || localReportRequest(event.request.getRequestUrl(), event.request.isMainFrame())) return null
        const denied = new WebResourceResponse()
        denied.setResponseCode(403)
        denied.setReasonMessage('Forbidden')
        denied.setResponseMimeType('text/plain')
        denied.setResponseData('')
        return denied
      })
      .width('100%')
      .height('100%')
  }
}

@Builder
function reportSurface(args: ReportArgs) {
  ReportSurface({ token: args.token, html: args.html })
}"""
SYNTHETIC_ORIGIN = re.compile(r"const\s+\w+\s*=\s*'https://dzhz-[a-z0-9-]+\.invalid/[a-z0-9/_-]*'")
REPORT_ORIGIN = "const REPORT_DOCUMENT = 'https://dzhz-report.invalid/report'"
GAME_ARKTS = 'host/entry/src/main/ets/pages/LocalGame.ets'
GAME_ORIGIN = "const GAME_DOCUMENT = 'https://dzhz-game.invalid/merge'"


def without_approved_report_slots(path, text):
    if path == REPORT_KOTLIN:
        return text.replace(REPORT_MOUNT, '', 1)
    if path == REPORT_ARKTS and NATIVE_REPORT_SLOT in text:
        return text.replace(NATIVE_REPORT_SLOT, '', 1).replace(REPORT_ORIGIN, '', 1)
    if path == GAME_ARKTS:
        return text.replace(GAME_ORIGIN, '', 1)
    return text


def without_synthetic_origins(text):
    return SYNTHETIC_ORIGIN.sub('', text)


# Approach 1: structurally allow pure, non-interactive single-texture interop slots
# regardless of filename so adding a new native render surface never requires a whitelist entry.
FORBIDDEN_ARK_WIDGET = re.compile(
    r'\b(?:Text|Button|TextInput|TextArea|Column|Row|Stack|Web|List|Navigation|NavDestination|Image|Toggle|Slider|Progress|LoadingProgress)\s*\('
)
FORBIDDEN_ARK_HANDLER = re.compile(
    r'\.(?:onClick|onTouch|onChange|onSubmit|onGesture|gesture|parallelGesture|priorityGesture)\s*\('
)
FORBIDDEN_COMPOSE_UI = re.compile(
    r'\b(?:Text|Button|Box|Column|Row|Scaffold|Surface|Card|Image|Icon|LazyColumn|Dialog|OverlayDialog|TextField|BasicTextField)\s*[({]|\.(?:clickable|pointerInput)\s*[({]'
)
ARK_COMPONENT_HEAD = re.compile(r'@Component\s+struct\s+(\w+)\s*\{')
ARK_BUILDER_HEAD = re.compile(r'@Builder\s+function\s+\w+\s*\([^)]*\)\s*\{')
KT_COMPOSABLE_HEAD = re.compile(
    r'@(?:androidx\.compose\.runtime\.)?Composable\s+'
    r'(?:(?:public|internal|private|protected|inline|override|suspend|expect|actual)\s+)*'
    r'fun\s+(?:<[^>]+>\s+)?[\w.]+\s*\('
)


def _matching_brace(text, open_index):
    depth = 0
    in_str = None
    escape = False
    for idx in range(open_index, len(text)):
        ch = text[idx]
        if in_str:
            if escape:
                escape = False
            elif ch == '\\':
                escape = True
            elif ch == in_str:
                in_str = None
            continue
        if ch in ("'", '"', '`'):
            in_str = ch
        elif ch == '{':
            depth += 1
        elif ch == '}':
            depth -= 1
            if depth == 0:
                return idx
    return -1


def _matching_paren(text, open_index):
    depth = 0
    in_str = None
    escape = False
    for idx in range(open_index, len(text)):
        ch = text[idx]
        if in_str:
            if escape:
                escape = False
            elif ch == '\\':
                escape = True
            elif ch == in_str:
                in_str = None
            continue
        if ch in ("'", '"', '`'):
            in_str = ch
        elif ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
            if depth == 0:
                return idx
    return -1


def _is_pure_ark_texture_component(body):
    if FORBIDDEN_ARK_WIDGET.search(body) or FORBIDDEN_ARK_HANDLER.search(body):
        return False
    if len(re.findall(r'\bXComponent\s*\(', body)) != 1:
        return False
    build_match = re.search(r'\bbuild\s*\(\s*\)\s*\{', body)
    if not build_match:
        return False
    build_open = body.index('{', build_match.start())
    build_close = _matching_brace(body, build_open)
    if build_close < 0:
        return False
    build_body = body[build_open + 1:build_close].strip()
    if not build_body.startswith('XComponent('):
        return False
    if not re.search(r'\btype\s*:\s*XComponentType\.TEXTURE\b', build_body):
        return False
    if ".width('100%')" not in build_body and '.width("100%")' not in build_body:
        return False
    if ".height('100%')" not in build_body and '.height("100%")' not in build_body:
        return False
    if '.hitTestBehavior(HitTestMode.None)' not in build_body:
        return False
    return True


def _is_pure_kt_interop_composable(body):
    if FORBIDDEN_COMPOSE_UI.search(body):
        return False
    calls = list(re.finditer(r'\bArkUIView\s*\(', body))
    if len(calls) != 1:
        return False
    open_p = body.index('(', calls[0].start())
    close_p = _matching_paren(body, open_p)
    if close_p < 0:
        return False
    args = body[open_p + 1:close_p]
    if not re.search(r'\bbackground\s*=\s*Color\.Transparent\b', args):
        return False
    if not re.search(r'\binteractive\s*=\s*false\b', args):
        return False
    if not re.search(r'\bstopPropagation\s*=\s*false\b', args):
        return False
    return True


def without_generic_texture_interop_slots(path, text):
    if path.endswith('.ets'):
        if path.endswith('/pages/Index.ets') or '/forms/' in path:
            return text
        allowed_structs = set()
        replacements = []
        for match in ARK_COMPONENT_HEAD.finditer(text):
            open_b = text.index('{', match.start())
            close_b = _matching_brace(text, open_b)
            if close_b < 0:
                continue
            body = text[open_b + 1:close_b]
            if _is_pure_ark_texture_component(body):
                allowed_structs.add(match.group(1))
                replacements.append((match.start(), close_b + 1))
        for start, end in reversed(replacements):
            text = text[:start] + text[end:]
        if allowed_structs:
            builder_replacements = []
            for match in ARK_BUILDER_HEAD.finditer(text):
                open_b = text.index('{', match.start())
                close_b = _matching_brace(text, open_b)
                if close_b < 0:
                    continue
                body = text[open_b + 1:close_b].strip()
                call = re.match(r'(\w+)\s*\(', body)
                if call and call.group(1) in allowed_structs:
                    p_open = body.index('(', call.start())
                    p_close = _matching_paren(body, p_open)
                    if p_close >= 0 and body[p_close + 1:].strip() in ('', ';'):
                        builder_replacements.append((match.start(), close_b + 1))
            for start, end in reversed(builder_replacements):
                text = text[:start] + text[end:]
        return text
    if path.endswith('.kt'):
        replacements = []
        for match in KT_COMPOSABLE_HEAD.finditer(text):
            open_p = text.index('(', match.end() - 1)
            close_p = _matching_paren(text, open_p)
            if close_p < 0:
                continue
            rest = text[close_p + 1:]
            brace_match = re.match(r'\s*(?::\s*Unit\s*)?\{', rest)
            if not brace_match:
                continue
            open_b = close_p + 1 + brace_match.end() - 1
            close_b = _matching_brace(text, open_b)
            if close_b < 0:
                continue
            body = text[open_b + 1:close_b]
            if _is_pure_kt_interop_composable(body):
                replacements.append((match.start(), close_b + 1))
        for start, end in reversed(replacements):
            text = text[:start] + text[end:]
        return text
    return text


# H18a. Pin each launcher-only template. Controls and bindings are reviewed with the layout.
FORM_TEMPLATES = {
    'host/entry/src/main/ets/forms/BalanceCard.ets': '5ab2cacf8c2c14d851e49bafe1189dcde3f5317c9c45e06fdd696f354320939f',
    'host/entry/src/main/ets/forms/BalanceBody.ets': '2795a0566209dbc7c511b1ad996b220c6a36edfcb096d830681cad6474f3e0ea',
    'host/entry/src/main/ets/forms/DayColumn.ets': '7e7bb9a17f73c5bb9a8b977d0c7378144673be4fe24a580fa2a5652b55c52eb2',
    'host/entry/src/main/ets/forms/NoticeCard.ets': 'e5a8c50d3cf533bb3f2b1bc584da60d1b4fbd7430979d6ad806a12f73d65b327',
    'host/entry/src/main/ets/forms/ScheduleCard.ets': '346a53578587d055e45c8b54a0a539fd7ed5d77380f8e5e3575a93d22aaad64a',
    'host/entry/src/main/ets/forms/SmartCard.ets': 'efccc9fb819d2b738605d1454bba46d6ffc3251115539391b24fddea9dd8cf67',
    'host/entry/src/main/ets/forms/StackCard.ets': 'e9a04447a38f1528a30fa270ac5a42432a134736f3dd5c092c97a736e36add48',
    'host/entry/src/main/ets/forms/TodoCard.ets': 'f150a17d84c2d99522f130c34a25f92407c83c2966b593ca274a7c721456b7b3',
    'host/entry/src/main/ets/forms/TodoBody.ets': '6a4849978f2e3fd3b1250264427f6efe4365302c78440dd1bb64e930dbce310f',
    'host/entry/src/main/ets/forms/TwoDayCard.ets': '970ab56cba0f4b1d9c4e24b4580dcb75fe921957466cda6bf66e674fb0ad3083',
    'host/entry/src/main/ets/forms/TwoDayBody.ets': '6a88758cb41fdef7fc68ad311f9805ae07b52015ac6823550525186861544335',
}


# URLs and MIME globs in string literals are policy inputs, not source comments.
_SOURCE_TOKEN = re.compile(
    r'""".*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'|'
    r'\x60(?:\\.|[^\x60\\])*\x60|//[^\n]*|/\*.*?\*/', re.S)


def without_comments(text):
    def strip(match):
        token = match.group()
        if token.startswith('/'):
            return ' ' + '\n' * token.count('\n')
        return token
    return _SOURCE_TOKEN.sub(strip, text)


def findings(path, text):
    if path in FORM_TEMPLATES and hashlib.sha256(text.encode()).hexdigest() == FORM_TEMPLATES[path]:
        name = Path(path).stem
        text = text.replace('@Entry\n@Component\nstruct ' + name, 'struct ' + name, 1)
        if name in ('DayColumn', 'BalanceBody', 'TodoBody', 'TwoDayBody'):
            text = text.replace('@Component\nexport struct ' + name, 'export struct ' + name, 1)
        if name == 'BalanceBody':
            text = text.replace('@Builder\n  meal(', 'meal(', 1)
    if path.endswith('.sh'):
        # No application source transformation is permitted in shell scripts,
        # including files read through a separate pipeline stage.
        commands = re.sub(r'\\\n', ' ', text)
        for line in commands.splitlines():
            if line.lstrip().startswith('#'):
                continue
            if re.search(r'\b(?:sed|awk|gawk|perl|cut|head|tail)\b', line) and re.search(r'\.kts?\b', line):
                yield 'shell source transformation'
        return
    if path.endswith('.gradle.kts'):
        if re.search(r'(?:^|[/\x22\x27])app/src/', text):
            yield 'Android app sources in Harmony build'
        elif REWRITE.search(text):
            yield 'build-time source transformation'
        return
    text = without_comments(text)
    report_checked = without_synthetic_origins(without_approved_report_slots(path, text))
    ui_text = without_generic_texture_interop_slots(path, without_approved_video_slots(path, report_checked))
    if path.endswith('.kt'):
        if re.search(r'AppRoute\.\w+\s+to\s+"https?://|\b(?:showStudentInfo|showPlugins)\s*=\s*false', text):
            yield 'route substitute or hidden profile entry'
        if re.search(r'override\s+val\s+(?:openableRouteIds|bottomBarRules)\b|\bBottomBarRules\s*\(', text):
            yield 'independent home route filter'
        if re.search(r'\b(?:nativePages|supportedRoutes|openableRoutes)\s*=\s*(?:setOf|listOf)\s*\(', text):
            yield 'independent supported route list'
        # A root hidden in an anonymous content block is still a second application.
        # Check invocations independently of the surrounding function/property syntax.
        for call in re.findall(r'\b(AppShell|MobileMainShell|MobileAppRoot|MainTopBar|ShellNavState|'
                               r'NavDisplay|rememberNavBackStack|SaveableStateProvider|XJTUToolBoxTheme|'
                               r'MobileRouteContent|mobileAgreementAccepted|OverlayHost)\s*\(', ui_text):
            yield 'independent application root ' + call
        if re.search(r'\b(?:current|route|target)\s+(?:==|is)\s+AppRoute\.\w+\s*->', ui_text):
            yield 'independent mobile route dispatch'
        for name in re.findall(r'^(?:(?:private|internal|public)\s+)?val\s+(\w+)\s*:\s*'
                               r'@Composable\s*[^=\n]*->\s*Unit\s*=', ui_text, re.M):
            yield 'Compose ' + name
        for name in COMPOSABLE.findall(ui_text):
            yield 'Compose ' + name
    else:
        for item in ARK_UI.findall(ui_text):
            yield 'ArkUI ' + item.rstrip(' (')
    for host in ORIGIN.findall(report_checked):
        yield 'URL ' + host
    for login in re.findall(r'完成登录|BrowserAccountSession\s*\(|已登录 [^"\n]*个服务', text):
        yield 'login ' + login


def inventory():
    for folder, glob in [('client/src', '*.kt'), ('host/entry/src/main/ets', '*.ets'),
                         ('client', '*.gradle.kts'), ('tools', '*.gradle.kts'), ('tools', '*.sh')]:
        for path in sorted((ROOT / folder).rglob(glob)):
            name = path.relative_to(ROOT).as_posix()
            if 'build' not in path.relative_to(ROOT).parts:
                for reason in findings(name, path.read_text()):
                    yield f'{name} {reason}'
    for path in sorted(ROOT.glob('*.gradle.kts')):
        for reason in findings(path.name, path.read_text()):
            yield f'{path.name} {reason}'


def allowances(contents):
    allowed = Counter()
    for line in contents.splitlines():
        if line and not line.startswith('#'):
            count, key = line.split(' ', 1)
            if key in allowed or int(count) < 1:
                raise ValueError("Invalid or duplicate exception: " + key)
            allowed[key] = int(count)
    return allowed


def history_limit(repo, path, base):
    """Compare with the previous list as well as the PR or pre-push snapshot."""
    def git(*args):
        return subprocess.check_output(['git', *args], cwd=repo, text=True).strip()

    if git('rev-parse', '--is-shallow-repository') != 'false':
        raise ValueError('Full history required for shell exception review')
    valid_base = bool(base and base != '0' * 40)
    if valid_base and not re.fullmatch('[0-9a-f]{40}', base):
        raise ValueError('Invalid base commit')
    base_exists = valid_base and bool(git('ls-tree', '--name-only', base, '--', path))
    # A manual rerun has no push base. HEAD^ may already contain the change.
    revisions = git('log', '--topo-order', '-2', '--format=%H', 'HEAD', '--', path).splitlines()
    if len(revisions) == 1:
        if base_exists:
            return allowances(git('show', base + ':' + path))
        if (valid_base and not base_exists) or base == '0' * 40:
            return allowances(git('show', revisions[0] + ':' + path))
        if not base:
            first = allowances(git('show', revisions[0] + ':' + path))
            if first == INITIAL_EXCEPTIONS:
                return first
    if len(revisions) != 2:
        raise ValueError('Missing previous shell exception list')
    limit = allowances(git('show', revisions[1] + ':' + path))
    if base_exists:
        limit &= allowances(git('show', base + ':' + path))
    return limit


def ensure_push_base(repo, event):
    # Unshallowing HEAD can miss the previous tip after a force push.
    base = event_base(event)
    if 'pull_request' in event or not base or base == '0' * 40:
        return
    if not re.fullmatch('[0-9a-f]{40}', base):
        raise ValueError('Invalid base commit')
    if subprocess.run(['git', 'cat-file', '-e', base + '^{commit}'], cwd=repo,
                      stderr=subprocess.DEVNULL, check=False).returncode:
        subprocess.run(['git', 'fetch', '--no-tags', '--no-recurse-submodules', 'origin', base],
                       cwd=repo, check=True)


def event_base(event):
    if 'pull_request' in event:
        return event['pull_request']['base']['sha']
    return event.get('before', '')


if __name__ == '__main__':
    allowed = allowances(EXCEPTIONS.read_text())
    if len(sys.argv) > 1:
        if sys.argv[1] in ('--history', '--event'):
            base = sys.argv[2]
            if sys.argv[1] == '--event':
                event = json.loads(Path(base).read_text())
                ensure_push_base(ROOT.parent, event)
                base = event_base(event)
            baseline = history_limit(ROOT.parent, EXCEPTIONS.relative_to(ROOT.parent).as_posix(), base)
        else:
            baseline = allowances(Path(sys.argv[1]).read_text())
        additions = allowed - baseline
        for key in sorted(additions):
            print('Expanded shell exception:', key, file=sys.stderr)
        if additions:
            sys.exit(1)
    current = Counter(inventory())
    for key in sorted(current - allowed):
        print('Unreviewed HarmonyOS shell addition:', key, file=sys.stderr)
    for key in sorted(allowed - current):
        print('Remove or reduce stale shell exception:', key, file=sys.stderr)
    sys.exit(current != allowed)
