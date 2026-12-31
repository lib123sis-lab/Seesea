"""Source integration checks; these are NOT Android lifecycle/device tests."""
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/org/fcitx/fcitx5/android'

def body(source, signature):
    start = source.index(signature)
    left = source.index('{', start)
    depth = 1
    right = left + 1
    while depth:
        depth += (source[right] == '{') - (source[right] == '}')
        right += 1
    return source[left + 1:right - 1]

class IntegrationContracts(unittest.TestCase):
    def setUp(self):
        self.service = (SRC/'input/FcitxInputMethodService.kt').read_text()
        self.session = (SRC/'input/InputSessionLifecycle.kt').read_text()
        self.daemon = (SRC/'daemon/FcitxDaemon.kt').read_text()

    def test_release_only_deduplicates_live_job_and_clears_own_identity(self):
        release = body(self.session, 'fun hide()')
        self.assertIn('deadline?.isActive == true', release)
        self.assertIn('finally', release)
        self.assertIn('deadline === currentCoroutineContext()[Job]', release)
        self.assertIn('if (canRelease(owner)) release { canRelease(owner) }', release)
        self.assertIn('release = ::releaseIdleSession', self.service)
        self.assertIn('FcitxDaemon.pauseIfOnlyClient(javaClass.name, stillIdle)',
                      body(self.service, 'private suspend fun releaseIdleSession('))

    def test_shutdown_paths_never_request_engine_start(self):
        for source, method in (
            (self.service, 'override fun onFinishInputView('),
            (self.service, 'override fun onUnbindInput('),
            (self.service, 'private suspend fun releaseIdleSession('),
            (self.session, 'fun finish()'),
            (self.session, 'fun reevaluate()'),
            (self.session, 'fun hide()'),
        ):
            code = body(source, method)
            self.assertNotIn('postFcitxJob', code, method)
            self.assertNotIn('runOnReady', code, method)

    def test_clients_changed_event_is_subscribed_and_removed(self):
        self.assertIn('addClientsChangedListener(onEngineClientsChanged)', body(self.service, 'override fun onCreate()'))
        self.assertIn('removeClientsChangedListener(onEngineClientsChanged)', body(self.service, 'override fun onDestroy()'))
        self.assertIn('notifyClientsChanged()', body(self.daemon, 'fun disconnect('))

    def test_cleanup_does_not_restart_stopped_engine_to_save(self):
        pause = body(self.daemon, 'suspend fun pauseIfOnlyClient(')
        self.assertNotIn('.runOnReady', pause)
        self.assertIn('realFcitx.save()', pause)
        self.assertIn('realFcitx.isReady', pause)

if __name__ == '__main__':
    unittest.main()
