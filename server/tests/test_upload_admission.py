"""Bounded upload admission, cancellation cleanup and background yielding."""
import sys
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'api'))
import audio

class UploadAdmissionTest(unittest.TestCase):
    def setUp(self):
        self.stack=[]
        for name,value in [('UPLOAD',threading.BoundedSemaphore(1)),('MANUAL_ADMISSION',threading.BoundedSemaphore(2)),('MANUAL_STATE',threading.Lock()),('MANUAL_WAITERS',0)]:
            p=patch.object(audio,name,value);p.start();self.stack.append(p)
    def tearDown(self):
        for p in reversed(self.stack):p.stop()
    def test_two_manual_uploads_wait_without_overlapping_and_background_resumes(self):
        audio.UPLOAD.acquire();entered=[];errors=[];ready=threading.Event()
        def manual(n):
            try:
                with audio.manual_slot(timeout=2):
                    entered.append(n)
                    self.assertFalse(audio.UPLOAD.acquire(blocking=False))
                    time.sleep(.025)
            except BaseException as e:errors.append(e)
        threads=[threading.Thread(target=manual,args=(n,)) for n in range(2)]
        for t in threads:t.start()
        deadline=time.monotonic()+1
        while audio.MANUAL_WAITERS<2 and time.monotonic()<deadline:time.sleep(.001)
        self.assertEqual(audio.MANUAL_WAITERS,2)
        self.assertFalse(audio.acquire_background(audio.UPLOAD))
        with self.assertRaises(audio.Rejected) as rejected:
            with audio.manual_slot(timeout=.01):self.fail('third request admitted')
        self.assertEqual(rejected.exception.status,429)
        audio.UPLOAD.release()
        for t in threads:t.join(2);self.assertFalse(t.is_alive())
        self.assertEqual(errors,[]);self.assertEqual(set(entered),{0,1})
        self.assertEqual(audio.MANUAL_WAITERS,0)
        self.assertTrue(audio.acquire_background(audio.UPLOAD));audio.UPLOAD.release()
    def test_timeout_does_not_enter_body_or_leak_admission(self):
        audio.UPLOAD.acquire()
        with self.assertRaises(audio.Rejected) as rejected:
            with audio.manual_slot(timeout=.001):self.fail('busy upload body read')
        self.assertEqual(rejected.exception.status,429)
        self.assertEqual(audio.MANUAL_WAITERS,0)
        audio.UPLOAD.release()
        with audio.manual_slot(timeout=.01):pass
        self.assertTrue(audio.MANUAL_ADMISSION.acquire(False));self.assertTrue(audio.MANUAL_ADMISSION.acquire(False))
        self.assertFalse(audio.MANUAL_ADMISSION.acquire(False))
        audio.MANUAL_ADMISSION.release();audio.MANUAL_ADMISSION.release()
    def test_body_failure_releases_shared_gate(self):
        with self.assertRaisesRegex(ValueError,'fixture'):
            with audio.manual_slot():raise ValueError('fixture')
        self.assertEqual(audio.MANUAL_WAITERS,0)
        self.assertTrue(audio.acquire_background(audio.UPLOAD));audio.UPLOAD.release()

if __name__=='__main__':unittest.main()
