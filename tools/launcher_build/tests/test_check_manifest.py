import unittest

from tools.launcher_build import check_manifest as cm

NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def manifest(extra="", main_exported="true", boot_exported="false", voice_exported="true"):
    return f"""<manifest {NS}><application>
<activity android:name="com.openstation.launcher.MainActivity" android:exported="{main_exported}"><intent-filter/></activity>
<activity-alias android:name=".YandexMusicActivity" android:exported="true" android:targetActivity=".MainActivity"/>
<activity-alias android:name=".RemoteSetupActivity" android:exported="true" android:targetActivity=".MainActivity"/>
<activity android:name=".app.VoiceAssistActivity" android:exported="{voice_exported}"><intent-filter/></activity>
<receiver android:name=".app.BootReceiver" android:exported="{boot_exported}"><intent-filter/></receiver>
<service android:name=".StationAudioService" android:exported="false"/>
{extra}
</application></manifest>"""


class ReleaseTest(unittest.TestCase):
    BOOT_OK = "if (intent.action == X) {}"

    def test_expected_manifest_passes(self):
        self.assertEqual([], cm.check_release(manifest(), self.BOOT_OK))

    def test_extra_exported_component_fails(self):
        p = cm.check_release(manifest('<activity android:name=".Other" android:exported="true"/>'), self.BOOT_OK)
        self.assertTrue(any("Other" in x for x in p))

    def test_implicit_export_through_intent_filter_is_counted(self):
        # targetSdk 28: компонент с intent-filter без атрибута экспортирован по умолчанию.
        p = cm.check_release(manifest('<service android:name=".Leak"><intent-filter/></service>'), self.BOOT_OK)
        self.assertTrue(any("Leak" in x for x in p))

    def test_component_without_filter_and_attribute_is_not_exported(self):
        self.assertEqual([], cm.check_release(manifest('<service android:name=".Quiet"/>'), self.BOOT_OK))

    def test_missing_expected_export_fails(self):
        p = cm.check_release(manifest(voice_exported="false"), self.BOOT_OK)
        self.assertTrue(any("VoiceAssistActivity" in x for x in p))

    def test_exported_boot_receiver_fails(self):
        p = cm.check_release(manifest(boot_exported="true"), self.BOOT_OK)
        self.assertTrue(any("BootReceiver экспортирован" in x for x in p))

    def test_boot_receiver_must_check_action(self):
        p = cm.check_release(manifest(), "class BootReceiver")
        self.assertTrue(any("intent.action" in x for x in p))

    def test_catalog_activity_not_in_release(self):
        p = cm.check_release(manifest('<activity android:name=".CatalogActivity" android:exported="false"/>'), self.BOOT_OK)
        self.assertTrue(any("CatalogActivity" in x for x in p))


class DebugTest(unittest.TestCase):
    def test_catalog_exported_false_passes(self):
        self.assertEqual([], cm.check_debug(manifest('<activity android:name=".CatalogActivity" android:exported="false"/>')))

    def test_catalog_exported_true_fails(self):
        self.assertTrue(cm.check_debug(manifest('<activity android:name=".CatalogActivity" android:exported="true"/>')))

    def test_no_catalog_passes(self):
        self.assertEqual([], cm.check_debug(manifest()))


class AppAttributesTest(unittest.TestCase):
    def test_ok(self):
        x = f'<manifest {NS}><application android:networkSecurityConfig="@xml/n" android:allowBackup="false"/></manifest>'
        self.assertEqual([], cm.check_app_attributes(x))

    def test_missing_config_and_backup(self):
        x = f'<manifest {NS}><application android:allowBackup="true"/></manifest>'
        self.assertEqual(2, len(cm.check_app_attributes(x)))


class NetworkConfigTest(unittest.TestCase):
    GOOD = """<network-security-config><base-config cleartextTrafficPermitted="false"/>
<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="false">127.0.0.1</domain>
<domain includeSubdomains="false">localhost</domain></domain-config></network-security-config>"""

    def test_good(self):
        self.assertEqual([], cm.check_network_config(self.GOOD))

    def test_base_cleartext_true_fails(self):
        self.assertTrue(cm.check_network_config(self.GOOD.replace('base-config cleartextTrafficPermitted="false"', 'base-config cleartextTrafficPermitted="true"')))

    def test_extra_domain_fails(self):
        self.assertTrue(cm.check_network_config(self.GOOD.replace("localhost", "example.com")))

    def test_subdomains_fail(self):
        self.assertTrue(cm.check_network_config(self.GOOD.replace('includeSubdomains="false">localhost', 'includeSubdomains="true">localhost')))

    def test_trust_anchors_fail(self):
        self.assertTrue(cm.check_network_config(self.GOOD.replace("</network-security-config>", "<debug-overrides/></network-security-config>")))


if __name__ == "__main__":
    unittest.main()
