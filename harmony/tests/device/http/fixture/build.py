"""Stage the fixture in a fresh directory and optionally build its unsigned HAP."""
import argparse
import ipaddress
import json
import os
import re
from pathlib import Path
import shutil
import ssl
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
LOCAL = Path.home() / '.local/share/harmony-dev'
PRIVATE = tuple(ipaddress.ip_network(cidr) for cidr in ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16', '127.0.0.0/8'))


def origin_for(address, port):
    host = ipaddress.IPv4Address(address)
    if not any(host in network for network in PRIVATE) or not 1 <= port <= 65535:
        raise ValueError('use an explicit loopback or RFC1918 IPv4 address and port')
    return f'https://{host}:{port}'


def validate_ca(path):
    with path.open('rb') as stream:
        pem = stream.read(16385)
    if len(pem) > 16384 or not re.fullmatch(
        rb'-----BEGIN CERTIFICATE-----\r?\n(?:[A-Za-z0-9+/=]+\r?\n)+-----END CERTIFICATE-----\s*', pem,
    ):
        raise ValueError('supply exactly one synthetic CA certificate in PEM format')
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.load_verify_locations(cadata=pem.decode('ascii'))
    if len(context.get_ca_certs()) != 1:
        raise ValueError('certificate must be a CA')
    return pem


def stage(project, origin, ca):
    native = 'entry/src/main/cpp'
    ets = 'entry/src/main/ets'
    engine = f'{native}/types/libhttp_fixture'

    def write(name, content):
        target = project / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding='utf-8')

    def config(name, value):
        write(name, json.dumps(value, indent=2) + '\n')

    def copy(src, dst):
        target = project / dst
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, target)

    config('oh-package.json5', {'modelVersion': '6.0.0', 'dependencies': {}})
    config('hvigor/hvigor-config.json5', {'modelVersion': '6.0.0', 'dependencies': {}})
    for prefix, task in (('', 'appTasks'), ('entry/', 'hapTasks')):
        write(prefix + 'hvigorfile.ts', f"import {{ {task} }} from '@ohos/hvigor-ohos-plugin'\n"
              f"export default {{ system: {task}, plugins: [] }}\n")
    config('build-profile.json5', {
        'app': {'products': [{'name': 'default', 'compatibleSdkVersion': '26.0.0', 'runtimeOS': 'HarmonyOS'}],
                'buildModeSet': [{'name': 'debug'}]},
        'modules': [{'name': 'entry', 'srcPath': './entry',
                     'targets': [{'name': 'default', 'applyToProducts': ['default']}]}],
    })
    config('entry/build-profile.json5', {
        'apiType': 'stageMode', 'targets': [{'name': 'default'}],
        'buildOption': {'externalNativeOptions': {'path': './src/main/cpp/CMakeLists.txt',
                                                  'abiFilters': ['arm64-v8a']}},
    })
    config('AppScope/app.json5', {
        'app': {'bundleName': 'org.dzhz.test.httpfixture', 'vendor': 'dzhz-test', 'versionCode': 1,
                'versionName': '1.0.0', 'icon': '$media:icon', 'label': '$string:app_name'},
    })
    config('AppScope/resources/base/element/string.json', {
        'string': [{'name': 'app_name', 'value': 'HTTP 对照夹具'}],
    })
    config('entry/src/main/module.json5', {
        'module': {
            'name': 'entry', 'type': 'entry', 'mainElement': 'EntryAbility', 'deviceTypes': ['phone'],
            'deliveryWithInstall': True, 'installationFree': False, 'pages': '$profile:main_pages',
            'requestPermissions': [{'name': 'ohos.permission.INTERNET'}],
            'abilities': [{'name': 'EntryAbility', 'srcEntry': './ets/entryability/EntryAbility.ets',
                           'exported': True, 'icon': '$media:icon', 'label': '$string:app_name',
                           'startWindowIcon': '$media:icon', 'startWindowBackground': '$color:window_background',
                           'skills': [{'entities': ['entity.system.home'], 'actions': ['ohos.want.action.home']}]}],
        },
    })
    config('entry/src/main/resources/base/profile/main_pages.json', {'src': ['pages/Index']})
    config('entry/src/main/resources/base/element/color.json', {
        'color': [{'name': 'window_background', 'value': '#ffffff'}],
    })
    config('entry/oh-package.json5', {'name': 'entry', 'version': '1.0.0',
                                   'dependencies': {'libhttp_fixture.so': 'file:./src/main/cpp/types/libhttp_fixture'}})
    config(f'{engine}/oh-package.json5', {'name': 'libhttp_fixture.so', 'version': '1.0.0', 'types': './Index.d.ts'})
    for src, dst in (
        (HERE / 'icon.svg', 'AppScope/resources/base/media/icon.svg'),
        (HERE / 'EntryAbility.ets', f'{ets}/entryability/EntryAbility.ets'),
        (HERE / 'Page.ets', f'{ets}/pages/Index.ets'),
        (HERE.parent / 'paired.ts', f'{ets}/pages/paired.ts'),
        (HERE.parent / 'network-kit.ts', f'{ets}/pages/network-kit.ts'),
        (HERE / 'bridge.cpp', f'{native}/bridge.cpp'),
        (HERE / 'CMakeLists.txt', f'{native}/CMakeLists.txt'),
        (HERE / 'Index.d.ts', f'{engine}/Index.d.ts'),
    ):
        copy(src, dst)
    raw = project / 'entry/src/main/resources/rawfile'
    raw.mkdir(parents=True, exist_ok=True)
    (raw / 'fixture-ca.pem').write_bytes(ca)
    write(f'{native}/fixture_config.h', f'inline constexpr char kFixtureOrigin[] = {json.dumps(origin)};\n')
    write(f'{ets}/pages/fixture-config.ts', f'export const fixtureOrigin = {json.dumps(origin)}\n')


def build_native(project, konan, konan_data, cache):
    native_libs = project / 'entry/libs/arm64-v8a'
    native_libs.mkdir(parents=True)
    versions = {'atomicfu': '0.33.0-0.1.0', 'kotlinx-coroutines-core': '1.11.0-0.1.0',
                'kotlinx-io-bytestring': '0.9.1-0.1.0', 'kotlinx-io-core': '0.9.1-0.1.0',
                'kotlinx-serialization-core': '1.11.0-0.1.0'}
    artifacts = {
        'io.ktor': ('client-core', 'client-curl', 'events', 'http', 'http-cio', 'io', 'serialization',
                    'sse', 'utils', 'websocket-serialization', 'websockets'),
        'org.jetbrains.kotlinx': tuple(versions),
    }
    libraries = []
    for group, names in artifacts.items():
        for name in names:
            artifact = 'ktor-' + name if group == 'io.ktor' else name
            version = '3.5.1-0.1.0' if group == 'io.ktor' else versions[name]
            path = cache / group / (artifact + '-ohosarm64') / version
            candidates = sorted(path.rglob('*.klib'))
            interop = ('client-curl', 'io', 'utils', 'atomicfu', 'kotlinx-coroutines-core')
            expected = 2 if name in interop else 1
            if len(candidates) != expected:
                raise ValueError(f'expected {expected} cached ARM64 KLIB(s) for {artifact}, got {len(candidates)}')
            for candidate in candidates:
                libraries.extend(('-library', str(candidate)))
    run_logged(project, [konan, '-target', 'ohos_arm64', '-produce', 'dynamic',
                    '-Xkonan-data-dir=' + str(konan_data), '-Xoverride-konan-properties=airplaneMode=true',
                    '-output', str(native_libs / 'libbench_curl.so'), *libraries,
                    HERE.parent / 'CurlBench.kt', HERE / 'CurlBridge.kt'])
    if not (native_libs / 'libbench_curl.so').is_file():
        raise ValueError('Kotlin/Native did not produce libbench_curl.so')


def run_logged(project, command, env=None):
    with (project / 'build.log').open('ab') as log:
        log.write(('\n=== ' + Path(command[0]).name + ' ===\n').encode())
        log.flush()
        subprocess.run(command, cwd=project, env=env, stdout=log, stderr=subprocess.STDOUT, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--address', required=True)
    parser.add_argument('--port', type=int, default=8443)
    parser.add_argument('--ca', type=Path, required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--native-only', action='store_true')
    mode.add_argument('--stage-only', action='store_true')
    parser.add_argument('--output', type=Path, help='new directory for the temporary project')
    parser.add_argument('--sdk-tools', type=Path, default=LOCAL / 'command-line-tools')
    parser.add_argument('--konanc', type=Path,
                        default=LOCAL / 'kotlin-native-prebuilt-linux-x86_64-2.4.21-0.1.0/bin/konanc')
    parser.add_argument('--konan-data', type=Path, default=LOCAL / 'home/.konan')
    parser.add_argument('--maven-cache', type=Path, default=LOCAL / 'home/.gradle/caches/modules-2/files-2.1')
    args = parser.parse_args()
    try:
        origin = origin_for(args.address, args.port)
        ca = validate_ca(args.ca)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.error(str(error))
    project = args.output.resolve() if args.output else Path(tempfile.mkdtemp(prefix='dzhz-http-hap-'))
    if args.output:
        project.mkdir()
    print(project, flush=True)
    stage(project, origin, ca)
    if args.stage_only:
        return
    try:
        build_native(project, args.konanc.resolve(), args.konan_data.resolve(), args.maven_cache.resolve())
        if args.native_only:
            return
        sdk_tools = args.sdk_tools.resolve()
        env = dict(os.environ)
        env['DEVECO_SDK_HOME'] = str(sdk_tools / 'sdk')
        env['PATH'] = str(sdk_tools / 'tool/node/bin') + os.pathsep + env['PATH']
        # The only OHPM dependency is a file: package staged above.
        run_logged(project, [sdk_tools / 'bin/ohpm', 'install', '--all', '--registry', 'http://127.0.0.1:9'], env)
        run_logged(project, [sdk_tools / 'bin/hvigorw', '--mode', 'module', '-p', 'product=default', '-p',
                             'module=entry@default', '-p', 'buildMode=debug', 'assembleHap', '--no-daemon'], env)
        hap = project / 'entry/build/default/outputs/default/entry-default-unsigned.hap'
        if not hap.is_file():
            raise ValueError('Hvigor did not produce the unsigned fixture HAP')
        print(hap)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f'{error}\nFixture project and any build log: {project}\n')



if __name__ == '__main__':
    main()
