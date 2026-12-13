"""Enforce the request limit before multipart parsing and during ASGI reads."""

from starlette.datastructures import Headers
from starlette.formparsers import MultiPartException
from starlette.responses import JSONResponse

from app.core.config import config


class BodySizeLimitMiddleware:
    def __init__(self, app):
        self.app = app
        self.max_mb = config.upload.MAX_REQUEST_SIZE_MB
        self.max_bytes = self.max_mb * 1024 * 1024

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        def too_large():
            return JSONResponse(
                {"detail": f"请求体过大（最大 {self.max_mb} MB）",
                 "path": scope["path"], "method": scope["method"], "max_size_mb": self.max_mb},
                status_code=413,
            )

        length = Headers(scope=scope).get("content-length")
        if length and length.isascii() and length.isdecimal():
            declared = length.lstrip("0") or "0"
            limit = str(self.max_bytes)
            if (len(declared), declared) > (len(limit), limit):
                await too_large()(scope, receive, send)
                return

        received = 0
        exceeded = False
        response_started = False

        async def limited_receive():
            nonlocal received, exceeded
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > self.max_bytes:
                    exceeded = True
                    # Starlette closes partially parsed multipart files on this exception.
                    raise MultiPartException("请求体超出限制")
            return message

        async def limited_send(message):
            nonlocal response_started
            if message["type"] == "http.response.start":
                if exceeded:
                    await too_large()(scope, receive, send)
                else:
                    await send(message)
                response_started = True
            elif not exceeded or not response_started:
                await send(message)

        try:
            await self.app(scope, limited_receive, limited_send)
        except MultiPartException:
            if not exceeded:
                raise
            if not response_started:
                await too_large()(scope, receive, send)
