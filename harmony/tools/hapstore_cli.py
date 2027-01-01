#!/usr/bin/env python3
"""Publish HAP Store submissions using a key from the Open API page."""

import argparse
import getpass
import http.client
import json
import os
from pathlib import Path
import re
import sys
import uuid


HOST = "www.sydxky.cn"
KEY_PAGE = f"https://{HOST}/api-open/"
ENDPOINT = "/api-open/upload_hap.php"
CHUNK_SIZE = 1024 * 1024
MAX_FILE_SIZE = 2 * 1024**3


def read_key():
    key = os.environ.get("HAPSTORE_API_KEY", "").strip()
    if not key:
        if not sys.stdin.isatty():
            raise ValueError(f"请先在 {KEY_PAGE} 登录并生成密钥，再通过 HAPSTORE_API_KEY 提供。")
        print(f"在 {KEY_PAGE} 登录并生成开放 API 密钥。", file=sys.stderr)
        key = getpass.getpass("开放 API 密钥（输入时不显示）: ").strip()
    if not re.fullmatch(r"hso_[0-9a-f]{64}", key):
        raise ValueError(f"请使用 {KEY_PAGE} 提供的开放 API 密钥。")
    return key


def multipart_fields(boundary, fields, extension):
    preamble = bytearray()
    for name, value in fields.items():
        if value is not None:
            preamble.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n'.encode())
            preamble.extend(str(value).encode("utf-8"))
            preamble.extend(b"\r\n")
    preamble.extend(
        f'--{boundary}\r\nContent-Disposition: form-data; name="hap_file"; filename="package{extension}"\r\n'
        'Content-Type: application/octet-stream\r\n\r\n'.encode()
    )
    return bytes(preamble), f"\r\n--{boundary}--\r\n".encode()


def request(key, operation=None, package=None, fields=None):
    headers = {"Authorization": f"Bearer {key}", "User-Agent": "HAP-Store-CLI/1.0"}
    connection = http.client.HTTPSConnection(HOST, timeout=660)
    try:
        if operation is None:
            connection.request("HEAD", ENDPOINT, headers=headers)
        else:
            extension = package.suffix.lower()
            if extension not in {".hap", ".app", ".hsp"} or not package.is_file():
                raise ValueError("请选择本机的 .hap、.app 或 .hsp 安装包。")
            boundary = uuid.uuid4().hex
            prefix, suffix = multipart_fields(boundary, {"operation": operation, **fields}, extension)
            with package.open("rb") as stream:
                remaining = os.fstat(stream.fileno()).st_size
                if not 0 < remaining <= MAX_FILE_SIZE:
                    raise ValueError("安装包大小超出 2 GiB，或文件为空。")
                headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
                headers["Content-Length"] = str(len(prefix) + remaining + len(suffix))
                connection.request("POST", ENDPOINT, headers=headers)
                connection.send(prefix)
                while remaining:
                    chunk = stream.read(min(CHUNK_SIZE, remaining))
                    if not chunk:
                        raise ValueError("上传时安装包被修改，请重新运行。")
                    connection.send(chunk)
                    remaining -= len(chunk)
                connection.send(suffix)
        response = connection.getresponse()
        if operation is None and response.status == 204:
            return {"status": "success", "message": "开放 API 密钥有效"}
        if response.status in {401, 403}:
            raise ValueError(f"密钥无效或已停用（HTTP {response.status}）。请检查 {KEY_PAGE}。")
        try:
            data = json.loads(response.read(CHUNK_SIZE))
        except (json.JSONDecodeError, UnicodeDecodeError):
            raise ValueError(f"HAP Store 返回 HTTP {response.status}，请稍后重试。") from None
        if not isinstance(data, dict) or response.status != 200 or data.get("status") != "success":
            message = data.get("message", "") if isinstance(data, dict) else ""
            raise ValueError(f"HTTP {response.status} {message}".strip())
        return data
    finally:
        connection.close()


def read_markdown(path):
    if path is None:
        return None
    with path.open(encoding="utf-8-sig") as file:
        content = file.read(10001)
    if len(content) > 10000:
        raise ValueError(f"{path.name} 超过 10000 字。")
    return content


def argument_parser():
    parser = argparse.ArgumentParser(description=f"HAP Store 投稿工具。登录并获取开放 API 密钥 {KEY_PAGE}")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("login", help="验证开放 API 密钥")
    submit = commands.add_parser("submit", help="上传安装包并创建新投稿")
    update = commands.add_parser("update", help="上传安装包并更新自己的投稿")
    for command in (submit, update):
        command.add_argument("package", type=Path, help="HAP、APP 或 HSP 安装包路径")
        command.add_argument("--notes-file", type=Path, help="UTF-8 Markdown 更新说明")
    submit.add_argument("--name", required=True)
    submit.add_argument("--description-file", type=Path, required=True, help="UTF-8 Markdown 应用介绍")
    submit.add_argument("--category", action="append", required=True, help="开放 API 页面列出的设备分类代码，可重复传入")
    submit.add_argument("--developer")
    submit.add_argument("--repo-url")
    update.add_argument("--id", type=int, required=True, help="我的投稿中的应用 ID")
    return parser


def main(argv=None):
    args = argument_parser().parse_args(argv)
    try:
        if args.command == "login":
            result = request(read_key())
        else:
            fields = {"update_notes": read_markdown(args.notes_file)}
            if args.command == "submit":
                fields.update(name=args.name, description=read_markdown(args.description_file),
                              categories=",".join(args.category), developer=args.developer, repo_url=args.repo_url)
            else:
                if args.id < 1:
                    raise ValueError("请选择有效的本人投稿 ID。")
                fields["id"] = args.id
            result = request(read_key(), args.command, args.package, fields)
        print(json.dumps(result, ensure_ascii=False))
        return 0
    except (ValueError, OSError, http.client.HTTPException, EOFError) as error:
        print(f"操作失败：{error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main())
