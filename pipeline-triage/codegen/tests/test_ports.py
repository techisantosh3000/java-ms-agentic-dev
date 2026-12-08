import http.server
import socket
import sys
import threading
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import check_ports as cp  # noqa: E402


class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(401)
        self.end_headers()

    def log_message(self, *a):
        pass


class PortsTest(unittest.TestCase):
    def test_any_http_status_is_reachable_and_closed_port_fails(self):
        srv = http.server.HTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        up = srv.server_address[1]
        s = socket.socket(); s.bind(("127.0.0.1", 0)); down = s.getsockname()[1]; s.close()
        self.assertEqual(cp.probe("127.0.0.1", up), "HTTP 401")
        self.assertTrue(cp.probe("127.0.0.1", down).startswith("FAIL"))
        self.assertEqual(cp.main([str(up)]), 0)
        self.assertEqual(cp.main([str(up), str(down)]), 1)
        srv.shutdown()


if __name__ == "__main__":
    unittest.main()
