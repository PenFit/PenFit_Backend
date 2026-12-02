import json
import os
import random
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

FIXTURES = Path(__file__).resolve().parent.parent / "src/test/resources/fixtures/penfit-ai-success-responses.json"

ROUTES = {
    "/passport": "pensionPassportAnalyze",
    "/plan": "pensionPlanGenerate",
    "/product": "productRecommendationsGenerate",
    "/transaction": "spendingMissionAnalyze",
}

DELAY_SECONDS = float(os.environ.get("MOCK_DELAY_SECONDS", "0"))
FAIL_STATUS = int(os.environ.get("MOCK_FAIL_STATUS", "0"))
FAIL_CODE = os.environ.get("MOCK_FAIL_CODE", "ANALYSIS_FAILED")
RATE_LIMIT_RATIO = float(os.environ.get("MOCK_RATE_LIMIT_RATIO", "0"))
ROUTE_DELAYS = {
    path: float(os.environ.get(f"MOCK_DELAY_{path.strip('/').upper()}", DELAY_SECONDS))
    for path in ("/passport", "/plan", "/product", "/transaction")
}
VERBOSE = os.environ.get("MOCK_VERBOSE", "0") == "1"

RATE_LIMIT_BODY = {
    "detail": "Error code: 429 - {'error': {'message': 'Rate limit reached for model "
              "`openai/gpt-oss-120b` on tokens per minute (TPM): Limit 8000, Used 7565, "
              "Requested 6676. Please try again in 46.8s.', 'type': 'tokens', "
              "'code': 'rate_limit_exceeded'}}"
}


def load_fixtures():
    with FIXTURES.open(encoding="utf-8") as file:
        return json.load(file)


class Handler(BaseHTTPRequestHandler):

    protocol_version = "HTTP/1.1"

    def do_GET(self):
        if self.path == "/health":
            self.respond(200, {"status": "UP"})
        else:
            self.respond(404, {"code": "NOT_FOUND", "message": self.path})

    def do_POST(self):
        body = self.read_body()

        if not self.headers.get("X-Internal-Api-Key"):
            self.respond(401, {"code": "INTERNAL_API_KEY_INVALID", "message": "missing api key"})
            return

        key = ROUTES.get(self.path)
        if key is None:
            self.respond(404, {"code": "NOT_FOUND", "message": self.path})
            return

        if VERBOSE:
            print(f"[mock-ai] {self.path}\n{body}\n", flush=True)

        if RATE_LIMIT_RATIO > 0 and random.random() < RATE_LIMIT_RATIO:
            self.respond(500, RATE_LIMIT_BODY)
            return

        delay = ROUTE_DELAYS.get(self.path, DELAY_SECONDS)
        if delay > 0:
            time.sleep(delay)

        if FAIL_STATUS:
            self.respond(FAIL_STATUS, {"code": FAIL_CODE, "message": "mock failure"})
            return

        fixtures = load_fixtures()
        if key not in fixtures:
            self.respond(501, {"code": "MODEL_ERROR", "message": f"fixture 없음: {key}"})
            return

        response = fixtures[key]
        if key == "productRecommendationsGenerate":
            response = reflect_candidates(response, body)

        self.respond(200, response)

    def read_body(self):
        if "chunked" in self.headers.get("Transfer-Encoding", "").lower():
            chunks = []
            while True:
                size = int(self.rfile.readline().split(b";")[0].strip() or b"0", 16)
                if size == 0:
                    self.rfile.readline()
                    break
                chunks.append(self.rfile.read(size))
                self.rfile.readline()
            return b"".join(chunks).decode("utf-8")

        length = int(self.headers.get("Content-Length", 0))
        return self.rfile.read(length).decode("utf-8") if length else ""

    def respond(self, status, payload):
        encoded = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def log_message(self, fmt, *args):
        pass


def reflect_candidates(response, body):
    try:
        candidates = json.loads(body).get("products") or []
    except json.JSONDecodeError:
        return response
    if len(candidates) < len(response["recommendedProducts"]):
        return response

    reflected = dict(response)
    reflected["recommendedProducts"] = [
        {**item, "productId": candidates[index]["productId"]}
        for index, item in enumerate(response["recommendedProducts"])
    ]
    return reflected


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8000
    print(f"[mock-ai] http://localhost:{port} 에서 대기", flush=True)
    print(f"[mock-ai] 지연 {ROUTE_DELAYS}, 실패 상태 {FAIL_STATUS or '없음'}, "
          f"429 비율 {RATE_LIMIT_RATIO}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
