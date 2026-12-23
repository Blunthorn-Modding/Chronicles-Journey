"""Check that a Git checkout contains all migrated source and permits source packages."""
from pathlib import Path
import argparse
import json
import subprocess
import sys

def verify(repo):
    repo = repo.resolve()
    base = ['git', '-c', f'safe.directory={repo.as_posix()}', '-C', str(repo)]
    all_tracked = set(subprocess.check_output(base + ['ls-files', '-z', '--cached']).decode().split('\0')) - {''}
    inventory = json.loads((repo / 'migration-source.json').read_text(encoding='utf-8'))
    required = set(inventory['source_files_sha256']) | set(inventory.get('auxiliary_source_files_sha256', {}))
    source_roots = [repo / 'src', *list((repo / 'versions').glob('*/src')), *list((repo / 'testing').glob('*/src'))]
    actual = {path.relative_to(repo).as_posix() for root in source_roots for path in root.rglob('*') if path.is_file()}
    tracked = all_tracked & (required | actual)
    missing = sorted(required - tracked)
    absent = sorted(required - actual)
    untracked = sorted(actual - tracked)
    probes = ['src/client/java/source_tracking/Probe.java', 'src/main/java/source_tracking/server/Probe.java',
              'src/test/java/source_tracking/server/Probe.java', 'testing/acoustics/src/client/java/source_tracking/Probe.java',
              'versions/1.21.1/src/client/java/source_tracking/Probe.java',
              'versions/1.21.1/src/main/java/source_tracking/server/Probe.java']
    ignored = subprocess.run(base + ['check-ignore', '--no-index', *probes], capture_output=True, text=True)
    assert ignored.returncode in (0, 1), ignored.stderr
    result = {'repository': repo.name, 'required_source_files': len(required), 'tracked_source_files': len(tracked),
              'missing_from_git': missing, 'missing_from_disk': absent, 'untracked_source_files': untracked,
              'ignored_source_probes': ignored.stdout.splitlines()}
    result['result'] = 'PASS' if not (missing or absent or untracked or result['ignored_source_probes']) else 'FAIL'
    return result

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    result = verify(args.repo)
    print(json.dumps(result, indent=2))
    sys.exit(0 if result['result'] == 'PASS' else 1)
