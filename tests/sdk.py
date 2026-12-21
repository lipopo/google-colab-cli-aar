"""Exercise the exact SSH payload in an isolated local Linux workspace."""
import os
from pathlib import Path
import sys
import tempfile
import time
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib/src/main/python"))
import mobile_metrics
import mobile_transport


class Failure(Exception):
    pass


class Worker(unittest.TestCase):
    def test_integrity(self):
        import io
        from mobile_transfer import write_frame, accept_file, TransferError
        # A corrupted transfer may leave a resumable part but must preserve the original.
        reader = io.BytesIO()
        for record in (dict(size=3), dict(offset=0), dict(chunk="YWJj"), dict(hash="wrong")):
            write_frame(reader,record)
        reader.seek(0)
        dst=Path("target")
        dst.write_bytes(b"original")
        with self.assertRaisesRegex(TransferError, "CHECKSUM"):
            accept_file(dst,reader,io.BytesIO(),lambda *_:None,True)
        self.assertEqual(dst.read_bytes(),b"original")
        Path("new").write_bytes(b"xyz123")
        events=[]
        self.run_remote("fileDownload",lambda done,_:events.append(done),
                        path="new",local="target",replace=True)
        self.assertEqual(events,[0,6])
        self.assertEqual(dst.read_bytes(),b"xyz123")
        self.assertFalse(list(Path.cwd().glob(".colab-part-*")))

    def test_package_commands(self):
        import mobile_environment as env
        with patch.object(env,"workspace",Path,create=True), patch("subprocess.run") as run:
            env.environment(dict(step="SYSTEM",cwd=".",packages=["git","libgl1"]))
            self.assertEqual(run.call_args.args[0],["apt-get","install","-y","--no-remove","git","libgl1"])
            env.environment(dict(step="PYTHON",cwd=".",packages=["torch>=2"],requirements="requirements.txt"))
            args=run.call_args.args[0]
            self.assertEqual(args[1:4],["-m","pip","install"])
            self.assertEqual(args[-3:],["torch>=2","-r","requirements.txt"])

    def test_environment(self):
        def prepare(step,**kwargs):
            return self.run_remote("prepare",cwd="project",step=step,**kwargs)
        prepare("DIRECTORY")
        prepare("DIRECTORY")
        Path("init.py").write_text('import os; open("hello","w").write(os.environ["VALUE"])')
        prepare("INIT",script="init.py",env={"VALUE":"demo"})
        self.assertEqual(Path("project/hello").read_text(),"demo")
        self.assertTrue(prepare("CHECK")["python"])
        with self.assertRaisesRegex(Failure,"INVALID_ARGUMENT"):
            prepare("SYSTEM",packages=["--option"])
        with self.assertRaisesRegex(Failure,"INVALID_ARGUMENT"):
            prepare("PYTHON",packages=["--option"])
        with self.assertRaisesRegex(Failure,"STEP_FAILED"):
            prepare("INIT",script="nonexistent.py")

    def test_integrations(self):
        import subprocess
        import types
        from unittest.mock import Mock
        import mobile_integrations as impl

        def git(*args):
            return subprocess.check_output(["git", *args], text=True, stderr=subprocess.DEVNULL).strip()

        git("init", "-b", "main", "seed")
        Path("seed/data").write_text("one")
        git("-C","seed","add","data")
        git("-C","seed","-c","user.name=test","-c","user.email=test@example.invalid","commit","-m","init")
        git("clone","--bare","seed","repo.git")
        def allow_local(*args, **kw):
            kw["env"]["GIT_ALLOW_PROTOCOL"] = "file"
            self.assertNotIn("test-credential",str(args))
            return original(*args, **kw)

        original = subprocess.check_output
        self.assertEqual(impl.github_url("org/test"), "https://github.com/org/test.git")
        with self.assertRaises(ValueError):
            impl.github_url("https://untrusted@repo")
        with patch.object(impl,"workspace",Path,create=True), patch.object(impl,"TransferError",Failure,create=True), \
             patch.object(impl,"github_url",return_value=str(self.root/"repo.git")), \
             patch("subprocess.check_output",side_effect=allow_local):
            def run(op, path="work", **args):
                return impl.github(dict(op=op, repo="org/test", path=str(self.root/path), **args))["revision"]
            first = run("gitClone",token="test-credential")
            self.assertEqual(first, run("gitClone","another"))
            Path("work/data").write_text("two")
            second = run("gitCommit",message="change",author="User",email="test@example.invalid",paths=["data"])
            self.assertNotEqual(first, second)
            self.assertEqual(second, run("gitPush"))
            self.assertEqual(second, run("gitPull","another"))
            self.assertEqual(Path("another/data").read_text(),"two")
            self.assertNotIn("test-credential",Path("work/.git/config").read_text())
        hub = types.ModuleType("huggingface_hub")
        hub.HfApi = Mock()
        hub.snapshot_download = Mock()
        api = hub.HfApi.return_value
        api.whoami.return_value = {"name":"demo"}
        api.upload_folder.return_value.oid = "rev1"
        with patch.dict(sys.modules, huggingface_hub=hub), patch.object(impl,"workspace",Path,create=True), \
             patch.object(impl,"sys",sys,create=True):
            self.assertEqual(impl.huggingface(dict(op="hfWho",token="test"))["name"],"demo")
            api.whoami.assert_called_once_with(token="test")
            for kind in ("dataset","model"):
                impl.huggingface(dict(op="hfDownload", repo="org/test", path="work", type=kind))
                self.assertEqual(hub.snapshot_download.call_args.kwargs["repo_type"],kind)
                self.assertIs(hub.snapshot_download.call_args.kwargs["token"],False)
            self.assertEqual(impl.huggingface(dict(op="hfUpload",repo="org/test",path="work",token="test"))["revision"],"rev1")

    def test_transfer(self):
        import hashlib
        data = os.urandom(4*1024*1024 + 9)
        source = self.root / "random"
        source.write_bytes(data)
        def stop(done, total):
            if done >= 524288:
                raise InterruptedError()
        for op, local in [("fileUpload", source), ("fileDownload", self.root/"download")]:
            params = dict(path="remote.bin", local=str(local), replace=False)
            with self.assertRaises(InterruptedError):
                self.run_remote(op, stop, **params)
            target = self.root/"remote.bin" if op=="fileUpload" else local
            self.assertFalse(target.exists())
            events = []
            result = self.run_remote(op, lambda done,total: events.append(done), **params)
            self.assertGreater(events[0],0)
            self.assertEqual(events[-1], len(data))
            self.assertEqual(result["sha256"], hashlib.sha256(data).hexdigest())
            self.assertEqual(target.read_bytes(),data)
            with self.assertRaisesRegex(Failure,"EXISTS"):
                self.run_remote(op, lambda *_:None, **params)

    def test_files(self):
        import zipfile
        self.run_remote("fileMkdir",path="project/empty")
        self.run_remote("fileWrite",path="project/code.txt",text="测试",replace=False)
        self.assertEqual(self.run_remote("fileRead",path="project/code.txt")["text"],"测试")
        self.run_remote("fileRename",path="project/code.txt",target="project/code.py")
        hits = self.run_remote("fileList",path=".",pattern="*.py")["files"]
        self.assertEqual([row["path"] for row in hits],["project/code.py"])
        self.run_remote("fileZip",path="project",target="a.zip")
        self.run_remote("fileUnzip",path="a.zip",target="unpacked")
        self.assertTrue(Path("unpacked/empty").is_dir())
        self.assertEqual(Path("unpacked/code.py").read_text(),"测试")
        self.run_remote("fileDelete",path="project/code.py")
        Path("link").symlink_to("unpacked/code.py")
        for path in ("../outside","link","/etc/passwd"):
            with self.assertRaisesRegex(Failure,"PERMISSION"):
                self.run_remote("fileRead",path=path)
        with zipfile.ZipFile("bad.zip","w") as z:
            z.writestr("../unsafe","x")
        with self.assertRaisesRegex(Failure,"PERMISSION"):
            self.run_remote("fileUnzip",path="bad.zip",target="extract")
        self.assertFalse(Path("extract").exists())

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(temp.name)
        self.root = Path.cwd()

    def run_remote(self, op, progress=None, **kw):
        args = [sys.executable, "-I", "-u", "-c",
                "import sys,json;exec(json.loads(sys.stdin.buffer.readline()))"]
        with patch.dict(sys.modules, mobile_sdk=sys.modules[__name__]):
            return mobile_transport.exchange(args, dict(os.environ, HOME=str(self.root)), dict(op=op, **kw), progress)

    def test_jobs(self):
        import base64
        def wait(job, target):
            for _ in range(45):
                state = self.run_remote("jobStatus", job=job)
                if state["status"] == target:
                    return state
                time.sleep(.1)
            self.fail(state)

        job = "a"*32
        Path("train.py").write_text("import sys;print('进度',sys.argv[1]);sys.exit(7)")
        self.run_remote("jobSubmit", job=job, script="train.py", args=["1 2"])
        self.assertEqual(wait(job, "FAILED")["code"], 7)
        with self.assertRaisesRegex(Failure,"EXISTS"):
            self.run_remote("jobSubmit", job=job, script="train.py")
        log = self.run_remote("jobLog", job=job, offset=0)
        self.assertEqual(base64.b64decode(log["data"]).decode(), "进度 1 2\n")
        self.assertFalse(self.run_remote("jobLog", job=job, offset=log["offset"])["data"])
        job = "b"*32
        worker = ("import signal,time,pathlib; "
                  "signal.signal(signal.SIGTERM,lambda *_:pathlib.Path('terminated').touch()); "
                  "pathlib.Path('ready').touch(); time.sleep(20)")
        Path("train.py").write_text("import subprocess,sys; "
            f"subprocess.run([sys.executable,'-c',{worker!r}])")
        self.run_remote("jobSubmit", job=job, script="train.py")
        wait(job,"RUNNING")
        for _ in range(50):
            if Path("ready").exists():
                break
            time.sleep(.05)
        self.assertTrue(Path("ready").exists())
        self.run_remote("jobCancel", job=job)
        wait(job,"CANCELLED")
        self.assertTrue(Path("terminated").exists())
        Path("train.py").write_text("import os;assert os.environ['CHECK']=='test-variable'")
        self.run_remote("jobSubmit", job="c"*32, script="train.py",env={"CHECK":"test-variable"})
        self.assertEqual(wait("c"*32,"SUCCEEDED")["code"],0)
        self.assertEqual(len(self.run_remote("jobList")["jobs"]),3)
        for file in (self.root / ".colab-mobile-jobs" / ("c"*32)).iterdir():
            self.assertNotIn(b"test-variable",file.read_bytes())
        self.assertEqual(self.run_remote("jobStatus",job="d"*32)["status"], "UNKNOWN")

    def test_metrics(self):
        data = self.run_remote("metrics")
        self.assertTrue(0 <= data["percent"] <= 100)
        self.assertGreater(data["cores"], 0)
        self.assertGreater(data["ram"], 0)
        self.assertGreaterEqual(data["disk"], data["free"])
        with patch("subprocess.check_output", return_value="A100, 75, 256, 65536, [N/A], 105.5\n"):
            card, = mobile_metrics.gpu_rows()
            self.assertIsNone(card["temperature"])
            self.assertEqual(card["total"], 65536*1048576)
        with patch("subprocess.check_output", side_effect=FileNotFoundError):
            self.assertIsNone(mobile_metrics.gpu_rows())


if __name__ == "__main__":
    unittest.main()
