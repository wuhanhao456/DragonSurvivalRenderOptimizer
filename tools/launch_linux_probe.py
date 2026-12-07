"""Headless Linux launcher for the existing validation probes (Xvfb + Mesa llvmpipe; no GPU, no account files).

Installs nothing itself: point --runtime at a directory prepared with
`java -jar neoforge-<version>-installer.jar --install-client <runtime>`. Missing vanilla libraries and
assets (sound files skipped) are fetched from Mojang's servers into that runtime. Each launch uses a fresh
`dsbr-validation-*` game directory and a fixed offline identity, then waits for the probe to stop the client.
`--probe load` runs no probe (DSRO optional) and stops the client once resource loading has finished, for
comparing load-time log errors with and without DSRO.

This is a software-rendering functional check only; it never produces performance evidence.
"""
from pathlib import Path
import argparse, hashlib, json, os, re, shutil, signal, subprocess, time, urllib.request, uuid

FLAGS = {
    'runtime': 'beloongrender.probe',            # RuntimeProbe: cache, glow, reload, modes, inventory previews
    'default-gpu': 'beloongrender.probe',        # RuntimeProbe with defaultModeOnly: fresh config renders with GPU
    'reload': 'beloongrender.reloadDiagnostic',  # ReloadTextureProbe: three resource reloads under Iris + Unbound
    'missing-deps': 'beloongrender.compatProbe', # FallbackProbe: DS and GeckoLib absent
    'multi': 'beloongrender.multiBenchmark',     # MultiDragonProbe: N dragons, frame timeline (+ GC events) per count
    'load': None,                                # no probe: stop once resource loading finished (DSRO optional)
}
# Every reload listener's prepare stage (GeckoLib parses animations there) completes before the apply stage logs atlases.
LOADED_MARKER, LOAD_SETTLE_SECONDS = 'gui.png-atlas', 15
RESULTS = {'runtime': 'probe-result.json', 'default-gpu': 'probe-result.json',
           'reload': 'reload-diagnostic-result.json', 'missing-deps': 'probe-result.json', 'multi': 'multi-result.json', 'load': None}


def allowed(item):
    if 'rules' not in item: return True
    accepted = False
    for rule in item['rules']:
        target = rule.get('os', {})
        if target.get('name', 'linux') != 'linux': continue
        if target.get('arch') and target['arch'] != 'x86_64': continue
        if any(rule.get('features', {}).values()): continue
        accepted = rule['action'] == 'allow'
    return accepted


def fetch(url, path, sha1=None):
    if path.is_file() and (sha1 is None or hashlib.sha1(path.read_bytes()).hexdigest() == sha1): return
    path.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(url, timeout=120) as response: data = response.read()
    if sha1 and hashlib.sha1(data).hexdigest() != sha1: raise ValueError('Checksum mismatch: ' + url)
    path.write_bytes(data)


def libraries(spec, root):
    result = []
    for lib in spec['libraries']:
        if not allowed(lib): continue
        artifact = lib.get('downloads', {}).get('artifact')
        if not artifact: continue
        path = root / 'libraries' / artifact['path']
        if artifact.get('url'): fetch(artifact['url'], path, artifact.get('sha1'))
        if not path.is_file(): raise ValueError('Missing library: ' + str(path))
        result.append((lib['name'], path))
    return result


def assets(vanilla, root):
    index = vanilla['assetIndex']
    index_path = root / 'assets/indexes' / (index['id'] + '.json')
    fetch(index['url'], index_path, index['sha1'])
    for name, entry in json.loads(index_path.read_text())['objects'].items():
        if name.endswith('.ogg'): continue  # no audio device in a headless container
        digest = entry['hash']
        fetch('https://resources.download.minecraft.net/' + digest[:2] + '/' + digest, root / 'assets/objects' / digest[:2] / digest, digest)
    return index['id']


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--runtime', type=Path, required=True)
    p.add_argument('--neoforge', default='neoforge-21.1.248')
    p.add_argument('--work', type=Path, required=True, help='Parent directory for fresh dsbr-validation-* instances')
    p.add_argument('--probe', choices=sorted(FLAGS), required=True)
    p.add_argument('--optimizer-jar', type=Path, help='Required except for --probe load, where omitting it gives a run without DSRO')
    p.add_argument('--validation-jar', type=Path, help='Required except for --probe load')
    p.add_argument('--mod', type=Path, action='append', default=[], help='Dependency jar copied into mods (repeatable)')
    p.add_argument('--shaderpack', type=Path, help='Enabled at startup through config/iris.properties')
    p.add_argument('--config', type=Path, action='append', default=[], help='Config file copied into config/ before launch (repeatable)')
    p.add_argument('--property', action='append', default=[], help='Extra probe system property key=value, e.g. beloongrender.counts=12 (repeatable)')
    p.add_argument('--stage', type=int, default=5, help='dsbr.validationStage; 4 disables re-render pose reuse')
    p.add_argument('--java', default='java')
    p.add_argument('--heap', default='3G')
    p.add_argument('--timeout', type=int, default=3600)
    a = p.parse_args()
    if a.probe != 'load' and not (a.optimizer_jar and a.validation_jar): p.error('--optimizer-jar and --validation-jar are required for this probe')

    runtime = a.runtime.resolve()
    neo = json.loads((runtime / 'versions' / a.neoforge / (a.neoforge + '.json')).read_text())
    vanilla = json.loads((runtime / 'versions' / neo['inheritsFrom'] / (neo['inheritsFrom'] + '.json')).read_text())
    client = runtime / 'versions' / vanilla['id'] / (vanilla['id'] + '.jar')
    seen, classpath = set(), []
    for name, path in libraries(neo, runtime) + libraries(vanilla, runtime):
        parts = name.split(':')
        key = ':'.join(parts[:2] + parts[3:])  # group:artifact[:classifier]; NeoForge's entry wins
        if key not in seen: seen.add(key); classpath.append(path)
    asset_index = assets(vanilla, runtime)

    root = a.work.resolve() / ('dsbr-validation-' + a.probe + '-' + time.strftime('%Y%m%d-%H%M%S'))
    for folder in ('mods', 'config', 'logs', 'natives'): (root / folder).mkdir(parents=True)
    (root / 'options.txt').write_text('onboardAccessibility:false\npauseOnLostFocus:false\nmaxFps:60\nenableVsync:false\nrenderDistance:6\nsimulationDistance:6\n')
    if a.optimizer_jar: shutil.copyfile(a.optimizer_jar, root / 'mods/optimizer.jar')
    if a.validation_jar: shutil.copyfile(a.validation_jar, root / 'mods/validation.jar')
    for mod in a.mod: shutil.copyfile(mod, root / 'mods' / mod.name)
    for config in a.config: shutil.copyfile(config, root / 'config' / config.name)
    if a.shaderpack:
        (root / 'shaderpacks').mkdir(); shutil.copyfile(a.shaderpack, root / 'shaderpacks' / a.shaderpack.name)
        (root / 'config/iris.properties').write_text('shadersEnabled=true\nshaderPack=' + a.shaderpack.name + '\n')
    elif any('iris' in mod.name for mod in a.mod):
        (root / 'config/iris.properties').write_text('shadersEnabled=false\n')

    values = {'auth_player_name': 'RenderProbe', 'auth_uuid': uuid.UUID(bytes=hashlib.md5(b'OfflinePlayer:RenderProbe').digest(), version=3).hex,
              'auth_access_token': '0', 'clientid': '', 'auth_xuid': '', 'user_type': 'legacy', 'version_type': 'release',
              'version_name': vanilla['id'], 'game_directory': str(root), 'assets_root': str(runtime / 'assets'), 'assets_index_name': asset_index,
              'natives_directory': str(root / 'natives'), 'launcher_name': 'DSROLinuxValidation', 'launcher_version': '1',
              'classpath': os.pathsep.join(map(str, classpath + [client])), 'library_directory': str(runtime / 'libraries'), 'classpath_separator': os.pathsep}

    def expand(items):
        output = []
        for item in items:
            if isinstance(item, dict):
                if not allowed(item): continue
                item = item['value']
            for value in item if isinstance(item, list) else [item]:
                output.append(re.sub(r'\$\{([^}]+)\}', lambda m: values[m[1]], value))
        return output

    properties = {} if FLAGS[a.probe] is None else {FLAGS[a.probe]: 'true', 'beloongrender.defaultModeOnly': str(a.probe == 'default-gpu').lower()}
    properties.update(item.split('=', 1) for item in a.property)
    argv = [a.java, '-Xms1G', '-Xmx' + a.heap, '-Ddsbr.validationStage=' + str(a.stage), *['-D' + k + '=' + v for k, v in properties.items()],
            *expand(vanilla['arguments']['jvm']), *expand(neo['arguments']['jvm']), neo['mainClass'],
            *expand(vanilla['arguments']['game']), *expand(neo['arguments']['game']), '--width', '854', '--height', '480']
    environment = dict(os.environ)
    environment.update({'LIBGL_ALWAYS_SOFTWARE': '1', 'GALLIUM_DRIVER': 'llvmpipe'})
    started = time.time()
    loaded = None
    with (root / 'logs/console.log').open('wb') as stream:
        process = subprocess.Popen(['xvfb-run', '-a', '-s', '-screen 0 1280x720x24', *argv], cwd=root, stdout=stream,
                                   stderr=subprocess.STDOUT, env=environment, start_new_session=True)
        try:
            while process.poll() is None:
                if time.time() - started > a.timeout: raise subprocess.TimeoutExpired(argv, a.timeout)
                time.sleep(2)
                log = root / 'logs/latest.log'
                if a.probe == 'load' and loaded is None and log.is_file() and LOADED_MARKER in log.read_text(errors='replace'): loaded = time.time()
                if loaded and time.time() - loaded > LOAD_SETTLE_SECONDS: break
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGTERM)
                try: process.wait(30)
                except subprocess.TimeoutExpired: os.killpg(process.pid, signal.SIGKILL); process.wait()
    result_path = None if RESULTS[a.probe] is None else root / RESULTS[a.probe]
    digest = lambda path: None if path is None else hashlib.sha256(path.read_bytes()).hexdigest()
    record = {'probe': a.probe, 'instance': str(root), 'exitCode': process.returncode, 'seconds': round(time.time() - started, 1),
              'stage': a.stage, 'properties': properties, 'resourcesLoaded': None if a.probe != 'load' else loaded is not None,
              'optimizerSha256': digest(a.optimizer_jar), 'validationSha256': digest(a.validation_jar),
              'mods': {mod.name: hashlib.sha256(mod.read_bytes()).hexdigest() for mod in a.mod},
              'shaderpack': None if not a.shaderpack else {a.shaderpack.name: hashlib.sha256(a.shaderpack.read_bytes()).hexdigest()},
              'configs': {config.name: hashlib.sha256(config.read_bytes()).hexdigest() for config in a.config},
              'result': json.loads(result_path.read_text()) if result_path and result_path.is_file() else None}
    (root / 'linux-launch.json').write_text(json.dumps(record, indent=2))
    print(json.dumps({k: v for k, v in record.items() if k != 'result'} | {'pass': (record['result'] or {}).get('pass')}))


if __name__ == '__main__':
    main()
