"""Stage the official OpenAI Codex CLI for one Android assets source set."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

VERSION = '0.130.0'
RELEASE = f'https://github.com/openai/codex/releases/download/rust-v{VERSION}'
# GitHub release asset SHA-256, checked before opening the tarball.
PACKAGES = {
    'arm64-v8a': ('aarch64', '1d7e00f2c22c3016b5bcb71c61010947b022a90e2901bc6baafe82256492c767'),
    'x86_64': ('x86_64', '16779e7b7857508a768a36d7d4e084eec336ec23946ed70a9b09489b8f861190'),
}


def sha256(path):
    digest = hashlib.sha256()
    with path.open('rb') as src:
        for block in iter(lambda: src.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def prepare(abi, assets, archive=None):
    arch, expected = PACKAGES[abi]
    name = f'codex-{arch}-unknown-linux-musl'
    assets.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=assets.parent) as tmp:
        if archive is None:
            archive = Path(tmp) / 'codex.tar.gz'
            subprocess.run(['curl', '-fsSL', '--proto', '=https', '--retry', '3',
                            '--connect-timeout', '30', '--max-time', '900',
                            '-o', str(archive), f'{RELEASE}/{name}.tar.gz'], check=True)
        if sha256(archive) != expected:
            raise ValueError(f'{name}.tar.gz SHA-256 mismatch')
        binary = Path(tmp) / 'codex'
        with tarfile.open(archive, 'r:gz') as tar:
            member = tar.getmember(name)
            if not member.isfile():
                raise ValueError(f'Expected regular file: {name}')
            with tar.extractfile(member) as src, binary.open('wb') as dst:
                shutil.copyfileobj(src, dst)
        digest = Path(tmp) / 'codex.sha256'
        digest.write_bytes(sha256(binary).encode('ascii'))
        target = assets / 'codex' / abi
        target.mkdir(parents=True, exist_ok=True)
        binary.replace(target / binary.name)
        digest.replace(target / digest.name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('abi', choices=PACKAGES)
    parser.add_argument('assets', type=Path)
    parser.add_argument('--archive', type=Path)
    args = parser.parse_args()
    prepare(args.abi, args.assets, args.archive)
