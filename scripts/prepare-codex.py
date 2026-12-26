"""Stage the official OpenAI Codex CLI for one Android assets source set."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

VERSION = '0.179.0'
RELEASE = f'https://github.com/openai/codex/releases/download/rust-v{VERSION}'
# GitHub release asset SHA-256, checked before opening the tarball.
PACKAGES = {
    'arm64-v8a': ('aarch64', '822d7addc8c196cb61a6e34a6f5f95bbd8a60932c348784e70d6535582097a04'),
    'x86_64': ('x86_64', '8b465d21c85547983e2b4c789f5c05075b746fcff7cd67455b65481c78c93e74'),
}


HOST_HASHES = {
    'arm64-v8a': '7dd644f82480a0b45ea7e0591b2a5153d3052d8493d952ef2dbd4d8562b20d35',
    'x86_64': '38d6eed0a9bd7c7aad9d038c9a9c3bad36edf669b9523aec4723abef11b3763a',
}


def sha256(path):
    digest = hashlib.sha256()
    with path.open('rb') as src:
        for block in iter(lambda: src.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def prepare(abi, assets, archive=None, host_archive=None):
    arch, expected = PACKAGES[abi]
    stage(abi, assets, arch, 'codex', expected, archive)
    stage(abi, assets, arch, 'codex-code-mode-host', HOST_HASHES[abi], host_archive)


def stage(abi, assets, arch, program, expected, archive):
    name = f'{program}-{arch}-unknown-linux-musl'
    assets.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=assets.parent) as tmp:
        if archive is None:
            archive = Path(tmp) / 'codex.tar.gz'
            subprocess.run(['curl', '-fsSL', '--proto', '=https', '--retry', '3',
                            '--connect-timeout', '30', '--max-time', '900',
                            '-o', str(archive), f'{RELEASE}/{name}.tar.gz'], check=True)
        if sha256(archive) != expected:
            raise ValueError(f'{name}.tar.gz SHA-256 mismatch')
        binary = Path(tmp) / program
        with tarfile.open(archive, 'r:gz') as tar:
            member = tar.getmember(name)
            if not member.isfile():
                raise ValueError(f'Expected regular file: {name}')
            with tar.extractfile(member) as src, binary.open('wb') as dst:
                shutil.copyfileobj(src, dst)
        digest = Path(tmp) / f'{program}.sha256'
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
    parser.add_argument('--host-archive', type=Path)
    args = parser.parse_args()
    prepare(args.abi, args.assets, args.archive, args.host_archive)
