"""Verify release metadata and file separation for both supported Minecraft targets."""
from pathlib import Path
from collections import Counter
import hashlib
import json
import re
import zipfile

repo = Path(__file__).resolve().parents[1]
properties = dict(line.split('=', 1) for line in (repo / 'gradle.properties').read_text(encoding='utf-8').splitlines() if '=' in line and not line.startswith('#'))
mod_id = re.search(r"rootProject.name = ['\"]([^'\"]+)", (repo / 'settings.gradle').read_text(encoding='utf-8')).group(1)
results = []
for minecraft in ('1.21.1', '1.21.10'):
    jar = repo / 'versions' / minecraft / 'build/libs' / f"{mod_id}-mc{minecraft}-{properties['mod_version']}.jar"
    with zipfile.ZipFile(jar) as archive:
        names = archive.namelist()
        assert not [name for name, count in Counter(names).items() if count > 1], 'Duplicate jar entries'
        metadata = json.loads(archive.read('fabric.mod.json'))
        assert metadata['id'] == mod_id
        assert metadata['version'] == properties['mod_version']
        assert metadata['depends']['minecraft'] == minecraft
        assert metadata['depends']['java'] == '>=21'
        if mod_id != 'chronicle_core':
            assert metadata['depends']['chronicle_core'] == properties['core_dependency']
            assert not any(name.startswith('io/github/chronicle/core/') for name in names), 'Core must remain a separate dependency'
        for configuration in metadata.get('mixins', []):
            configuration = configuration if isinstance(configuration, str) else configuration['config']
            mixins = json.loads(archive.read(configuration))
            for side in ('mixins', 'client', 'server'):
                for name in mixins.get(side, []):
                    assert mixins['package'].replace('.', '/') + '/' + name.replace('.', '/') + '.class' in names, name
        if minecraft == '1.21.1':
            for definition in (repo / 'src/main/resources/assets').glob('*/items/*.json'):
                legacy = f"assets/{definition.parent.parent.name}/models/item/{definition.name}"
                assert legacy in names, f'Missing legacy item model: {legacy}'
        if minecraft == '1.21.1':
            for name in names:
                if name.endswith('pack.mcmeta'):
                    assert json.loads(archive.read(name))['pack']['pack_format'] in (34, 48), name
                if '/recipe/' in name and name.endswith('.json'):
                    recipe = json.loads(archive.read(name))
                    for ingredient in recipe.get('key', {}).values():
                        assert not isinstance(ingredient, str), f'Newer ingredient format in {name}'
        for nested in metadata.get('jars', []):
            assert nested['file'] in names
    results.append({'minecraft': minecraft, 'version': metadata['version'], 'artifact': str(jar), 'sha256': hashlib.sha256(jar.read_bytes()).hexdigest()})
print(json.dumps({'result': 'PASS', 'targets': results}, indent=2))
