"""Launch the dedicated browser used by the Qwen webpage OCR adapter."""
import argparse
import os
from pathlib import Path
import shutil
import socket
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=9222)
    parser.add_argument("--chrome", default=os.getenv("OCR_QWEN_WEB_CHROME"))
    parser.add_argument("--profile", type=Path, default=Path.home() / ".ailearn" / "qwen-web-chrome")
    options = parser.parse_args()

    chrome = (options.chrome or shutil.which("google-chrome") or shutil.which("chromium")
              or "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
    if not Path(chrome).is_file():
        parser.error("未找到 Chrome，请用 --chrome 指定可执行文件")
    if not 1024 <= options.port <= 65535:
        parser.error("请选择有效的本地调试端口")
    with socket.socket() as probe:
        try:
            probe.bind(("127.0.0.1", options.port))
        except OSError:
            parser.error("端口已占用，请核对专用浏览器是否已经启动")

    profile = options.profile.expanduser().resolve()
    profile.mkdir(parents=True, mode=0o700, exist_ok=True)
    profile.chmod(0o700)
    subprocess.Popen(
        [chrome, f"--user-data-dir={profile}", f"--remote-debugging-port={options.port}",
         "--remote-debugging-address=127.0.0.1", "https://www.qianwen.com/"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True,
    )
    print("已请求启动千问专用浏览器。首次使用请在打开的窗口登录千问，之后保持该浏览器运行。")


if __name__ == "__main__":
    main()
