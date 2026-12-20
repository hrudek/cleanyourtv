"""Fork-specific resource regressions; offline and independent of ADB."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


class FireTvConfigTest(unittest.TestCase):
    def setUp(self):
        root = ET.parse(ROOT / 'launcher/app/src/main/res/values/config.xml').getroot()
        self.values = {node.attrib['name']: node for node in root if 'name' in node.attrib}

    def test_existing_dock_order_is_preserved(self):
        self.assertEqual([item.text for item in self.values['dock_apps']], [
            'com.netflix.ninja', 'com.amazon.firebat', 'com.amazon.firetv.youtube', 'com.disney.disneyplus'])

    def test_home_redirect_and_bottom_only_library_are_preserved(self):
        self.assertEqual(self.values['stock_home_redirect'].text, 'com.amazon.tv.launcher')
        self.assertEqual(self.values['app_library'].text, 'true')
        self.assertEqual(self.values['library_button'].text, 'false')
        self.assertEqual(list(self.values['top_bar_apps']), [])

    def test_new_options_do_not_silently_change_existing_behavior(self):
        for name in ('power_on_home', 'date_below_clock', 'library_ok_opens', 'open_on_start_on_wake',
                     'volume_pauses_filter', 'back_opens_clock', 'home_ignore_channel_keys', 'settings_key_clear_task'):
            self.assertEqual(self.values[name].text, 'false', name)
        for name in ('dock_band', 'show_library_pill'):
            self.assertEqual(self.values[name].text, 'true', name)

    def test_hidden_tiles_are_still_cosmetic(self):
        hidden = {item.text for item in self.values['hidden_apps']}
        self.assertTrue({'com.amazon.spiderpork', 'com.amazon.firetv.troubleshooting',
                         'com.amazon.ssm', 'com.amazon.vizzini.ftvcds',
                         'com.android.providers.downloads.ui', 'com.amazon.minitv.android.app',
                         'com.amazon.ftv.profilepicker', 'com.amazon.tv.launcher'} <= hidden)
        self.assertNotIn('com.amazon.firebat', hidden)

    def test_no_launcher_network_permission(self):
        manifest = ET.parse(ROOT / 'launcher/app/src/main/AndroidManifest.xml').getroot()
        name = '{http://schemas.android.com/apk/res/android}name'
        self.assertNotIn('android.permission.INTERNET',
                         [item.attrib.get(name) for item in manifest.findall('uses-permission')])

    def test_key_handling_inputs_match_3_1(self):
        self.assertEqual(self.values['key_filter'].text, 'true')
        for name in ('app_keys', 'settings_key_scancodes', 'settings_key_keycodes'):
            self.assertEqual(list(self.values[name]), [], name)
        for name in ('home_long_press_home', 'consume_volume_keys', 'gamepad_passthrough', 'volume_pauses_filter'):
            self.assertEqual(self.values[name].text, 'false', name)


class FireHomeRedirectWiringTest(unittest.TestCase):
    def test_fire_redirect_skips_upstream_rechecks(self):
        source = (ROOT / 'launcher/app/src/main/java/com/gathin/tvhome/HomeKeyService.java').read_text()
        body = source[source.index('private void redirectFromStockHome()'):]
        body = body[:body.index('\n    }\n')]
        fire = body.index('if (fireHome != null)')
        self.assertLess(fire, body.index('rechecksLeft = REDIRECT_RECHECKS'))
        self.assertIn('openHome();\n            return;', body[fire:])

    def test_sleep_wake_checks_never_wake_the_tv(self):
        java = ROOT / 'launcher/app/src/main/java/com/gathin/tvhome'
        for name in ('FireHomeRedirect.java', 'HomeKeyService.java'):
            source = (java / name).read_text()
            for forbidden in ('WakeLock', 'setTurnScreenOn', 'FLAG_TURN_SCREEN_ON', 'ACQUIRE_CAUSES_WAKEUP',
                              'injectInputEvent', 'getRootInActiveWindow', 'RTC_WAKEUP', 'ELAPSED_REALTIME_WAKEUP'):
                self.assertNotIn(forbidden, source, f'{name}: {forbidden}')


if __name__ == '__main__':
    unittest.main()
