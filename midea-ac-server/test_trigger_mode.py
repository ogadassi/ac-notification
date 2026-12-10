"""Unit tests for the optional 'mode' on /api/v1/ac/trigger (Winter Mode heating). No AC or network needed."""
import time
import unittest
from unittest import mock

import midea_server


class TriggerModeTest(unittest.TestCase):
    def setUp(self):
        self.client = midea_server.app.test_client()
        self.calls = []

        async def fake_control_ac(power_state=True, target_temp=22.0, mode="cool"):
            self.calls.append((power_state, target_temp, mode))
            return True, "ok"

        patches = [
            mock.patch.object(midea_server, "control_ac", fake_control_ac),
            mock.patch.object(midea_server, "check_auth", lambda: True),
            mock.patch.object(midea_server, "load_config", lambda: None),
            mock.patch.object(midea_server.nest_broadcaster, "broadcast_ac_trigger_async", lambda **kw: None),
        ]
        for p in patches:
            p.start()
            self.addCleanup(p.stop)

    def post(self, **payload):
        payload.setdefault("timestamp", int(time.time() * 1000))
        return self.client.post("/api/v1/ac/trigger", json=payload)

    def test_heat_is_passed_to_the_ac_and_echoed(self):
        resp = self.post(action="ac_on", target_temp=25, mode="heat")
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.get_json()["mode"], "heat")
        self.assertEqual(self.calls, [(True, 25.0, "heat")])

    def test_mode_defaults_to_cool(self):
        resp = self.post(action="ac_on", target_temp=22)
        self.assertEqual(resp.get_json()["mode"], "cool")
        self.assertEqual(self.calls[0][2], "cool")

    def test_unknown_mode_is_rejected(self):
        resp = self.post(action="ac_on", mode="dry")
        self.assertEqual(resp.status_code, 400)
        self.assertEqual(self.calls, [])

    def test_turning_off_has_no_mode(self):
        resp = self.post(action="ac_off")
        self.assertNotIn("mode", resp.get_json())


if __name__ == "__main__":
    unittest.main()
