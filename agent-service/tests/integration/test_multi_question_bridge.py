import shutil
import subprocess
from pathlib import Path


def test_multi_question_bridge():
    node = shutil.which("node")
    assert node is not None, "node is required for the multi-question bridge test"
    script = Path(__file__).with_suffix(".mjs")
    result = subprocess.run(
        [node, "--test", "--test-reporter=tap", str(script)],
        capture_output=True, text=True, timeout=30,
    )
    assert result.returncode == 0, result.stdout + result.stderr
