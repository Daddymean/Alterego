#!/usr/bin/env python3
"""QA-ART-02 deterministic emulator baseline; no ARTEMIS/model calls.

Run only inside the dedicated loopback-only network namespace with a fresh AVD.
Fixed synthetic commands. No generic shell, personal device or release eligibility.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

PACKAGE = 'com.aistudio.mirrorpersona.zkvypw.grimlab20261226'
COMPONENT = PACKAGE + '/com.example.MainActivity'
REVISION = '757c964c3fc514de27414ec9a43699e52efcc011'
ARTIFACT_ID = 17893288649
ZIP_SHA = '670827d6cbf68379ca268c0069f1c861a0945af510968fde3376634ee51f9fa0'
APK_SHA = '99e835acf9e53a68a569b36e840b7caf143cb9ab8d932fd0c3005fceeb4410f6'
SERIAL = 'emulator-5554'
AVD = 'artemis-lab'
EXPECTED_MEMORY = 'Recall enabled • /memory off or /memory on\nlab = blue teapot'
EMPTY_MEMORY = 'Recall enabled • /memory off or /memory on\nNo saved memories. Use /remember topic = fact.'
ASSERTIONS = ('isolated_emulator', 'verified_apk', 'initial_memory_empty', 'save_acknowledged', 'process_stopped', 'restart_memory_exact', 'daily_app_absent')


class GateError(RuntimeError):
    pass


def require_loopback(interfaces, routes):
    if interfaces != ['lo'] or any(line.split()[0] != 'lo' for line in routes.splitlines()[1:] if line.strip()):
        raise GateError('host network is not loopback-only')


def require_devices(output):
    rows = [line.split() for line in output.splitlines() if line.strip() and not line.startswith('List of devices attached')]
    if rows != [[SERIAL, 'device']]:
        raise GateError('expected exactly one online disposable emulator')


def require_install_success(output):
    lines = output.strip().splitlines()
    if lines not in (['Success'], ['Performing Streamed Install','Success'], ['Performing Push Install','Success']):
        raise GateError('unexpected ADB installation result')


def require_packages(output, *, installed):
    expected = ['package:' + PACKAGE] if installed else []
    if output.split() != expected:
        raise GateError('unexpected third-party package set')


def require_focus(output):
    lines = [line.strip() for line in output.splitlines() if line.strip().startswith('mCurrentFocus=')]
    if len(lines) != 1 or re.fullmatch(r'mCurrentFocus=Window\{[^{}]* u0 ' + re.escape(COMPONENT) + r'\}', lines[0]) is None:
        raise GateError('foreground is not the exact Grim Lab activity (focus rows='+str(len(lines))+')')


def _node(nodes, *, text=None, cls=None):
    matches = [n for n in nodes if n.get('package') == PACKAGE and (text is None or n.get('text') == text) and (cls is None or n.get('class') == cls)]
    if len(matches) != 1 or matches[0].get('enabled') != 'true':
        raise GateError('required unique, enabled lab UI element missing (matches='+str(len(matches))+', enabled='+str(sum(n.get('enabled')=='true' for n in matches))+')')
    return matches[0]


def tap_point(nodes, *, text=None, cls=None):
    n = _node(nodes, text=text, cls=cls)
    match = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', n.get('bounds',''))
    if not match:
        raise GateError('invalid UI bounds')
    x1,y1,x2,y2 = map(int,match.groups())
    if not (0 <= x1 < x2 <= 4096 and 0 <= y1 < y2 <= 4096):
        raise GateError('invalid UI bounds')
    return ((x1+x2)//2,(y1+y2)//2)


def assert_memory(nodes):
    _node(nodes, text=EXPECTED_MEMORY)


# Fixed wrong expected value; this only inspects the same observed lab tree.
WRONG_MEMORY = EXPECTED_MEMORY.replace('blue teapot', 'red teapot')


def reject_wrong_memory(nodes):
    assert_memory(nodes)  # An absent/malformed tree cannot count as rejection.
    if any(n.get('package') == PACKAGE and n.get('text') == WRONG_MEMORY for n in nodes):
        raise GateError('negative control: wrong memory text unexpectedly present')
    try:
        _node(nodes, text=WRONG_MEMORY)
    except GateError:
        return
    raise GateError('negative control: wrong expected memory accepted')


def negative_control_receipt(status):
    if status not in ('pass', 'fail'):
        raise GateError('invalid negative control status')
    return {'schema':1,'mode':'deterministic_emulator_negative_control','revision':REVISION,
            'artifact_id':ARTIFACT_ID,'apk_sha256':APK_SHA,'device_serial':SERIAL,
            'case':'grim-lab-wrong-expected-memory','negative_control_status':status,
            'artemis_engine':'not_run','release_eligible':False}


def run_negative_control(lab):
    require_packages(lab.device('shell','pm','list','packages','-3'),installed=True)
    def positive_observation(nodes):
        assert_memory(nodes)
        return nodes

    nodes=lab.wait(positive_observation,stage='negative_control_positive')
    reject_wrong_memory(nodes)
    require_packages(lab.device('shell','pm','list','packages','-3'),installed=True)
    return negative_control_receipt('pass')


def receipt(assertions, status):
    if (status not in ('pass','fail','not_run') or tuple(assertions) != ASSERTIONS[:len(assertions)] or (status == 'pass' and tuple(assertions) != ASSERTIONS)):
        raise GateError('invalid evidence sequence or incomplete pass')
    return {'schema':1,'mode':'deterministic_emulator','revision':REVISION,'artifact_id':ARTIFACT_ID,'apk_sha256':APK_SHA,'device_serial':SERIAL,'case':'grim-lab-restart','assertions':list(assertions),'device_status':status,'artemis_engine':'not_run','release_eligible':False}


def validate_observer_receipt(data):
    if not isinstance(data,dict) or set(data)!=set(('schema','mode','upstream_revision','serial','observer','artemis_engine','width','height','pixel_sha256','release_eligible')):
        raise GateError('invalid observer receipt fields')
    if (data['schema']!=1 or data['mode']!='artemis_capture_primitive' or
        data['upstream_revision']!='351ca8422f7b5b54e80a9c1ce03a222e02415b6b' or
        data['serial']!=SERIAL or data['observer']!='pass' or data['artemis_engine']!='not_run' or
        data['release_eligible'] is not False or
        any(type(data[k]) is not int or not 0<data[k]<=4096 for k in ('width','height')) or
        not isinstance(data['pixel_sha256'],str) or not re.fullmatch('[0-9a-f]{64}',data['pixel_sha256'])):
        raise GateError('invalid observer receipt values')
    return data


def run_observer(lab,python):
    lab.focus()
    require_packages(lab.device('shell','pm','list','packages','-3'),installed=True)
    try:
        result=subprocess.run([str(python),'-I',str(Path(__file__).with_name('artemis_observer.py').resolve())],
                              capture_output=True,text=True,timeout=75,check=False)
    finally:
        lab.focus()
        require_packages(lab.device('shell','pm','list','packages','-3'),installed=True)
    # Never echo upstream output; accept only the final strict receipt.
    lines=result.stdout.splitlines()
    if not lines:
        raise GateError('observer returned no receipt')
    try:
        data=json.loads(lines[-1])
    except ValueError:
        raise GateError('observer returned malformed receipt') from None
    if result.returncode:
        from artemis_observer import STAGES,DENY_EVENTS
        d=data if isinstance(data,dict) else {}
        reason=d.get('reason_type','unknown')
        if not isinstance(reason,str) or not re.fullmatch('[A-Za-z_]{1,60}',reason): reason='unknown'
        stage=d.get('stage','unknown')
        if not isinstance(stage,str) or stage not in STAGES: stage='unknown'
        event=d.get('denied_event','none')
        if not isinstance(event,str) or event not in DENY_EVENTS|{'none','subprocess.Popen'}: event='unknown'
        captures=d.get('captures',0)
        if type(captures) is not int or captures not in (0,1): captures='unknown'
        denied=d.get('denied_count',0)
        if type(denied) is not int or not 0<=denied<=1000000: denied='unknown'
        raise GateError(f'observer failed: {reason}; stage={stage}; denied_event={event}; captures={captures}; denied_count={denied}')
    return validate_observer_receipt(data)


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream,'sha256').hexdigest()


def extract(archive, apk):
    if sha(archive) != ZIP_SHA:
        raise GateError('CI archive digest mismatch')
    with zipfile.ZipFile(archive) as z:
        if z.namelist() != ['app-debug.apk'] or z.getinfo('app-debug.apk').file_size != 34229424:
            raise GateError('unexpected CI archive layout')
        with apk.open('xb') as f:
            f.write(z.read('app-debug.apk'))
    if sha(apk) != APK_SHA:
        raise GateError('APK digest mismatch')


class Lab:
    def __init__(self, adb):
        self.adb = str(adb)

    def _run(self, args, timeout=12, allow_missing=False):
        r = subprocess.run([self.adb,*args], capture_output=True,text=True,timeout=timeout,check=False)
        if r.returncode and not (allow_missing and r.returncode == 1 and not r.stdout.strip() and not r.stderr.strip()):
            raise GateError('ADB operation unsuccessful: '+args[0])
        return r.stdout

    def device(self, *args, **kwargs):
        self._guard()
        return self._run(['-s',SERIAL,*args],**kwargs)

    def _guard(self):
        require_loopback([name for _,name in socket.if_nameindex()],Path('/proc/net/route').read_text())
        require_devices(self._run(['devices']))

    def preflight(self):
        self._guard()
        if self.device('shell','getprop','ro.kernel.qemu').strip() != '1' or self.device('shell','getprop','ro.boot.qemu.avd_name').strip() != AVD:
            raise GateError('not the dedicated AVD')
        require_packages(self.device('shell','pm','list','packages','-3'),installed=False)

    def install(self, apk):
        if sha(apk) != APK_SHA:
            raise GateError('APK digest mismatch before install')
        require_install_success(self.device('install',str(apk),timeout=90))
        require_packages(self.device('shell','pm','list','packages','-3'),installed=True)
        paths = self.device('shell','pm','path',PACKAGE).splitlines()
        if len(paths)!=1 or not re.fullmatch(r'package:/data/app/[a-zA-Z0-9_~=./-]+/base\.apk',paths[0]):
            raise GateError('unexpected installed APK path')
        actual = self.device('shell','sha256sum',paths[0].removeprefix('package:')).split()
        if not actual or actual[0]!=APK_SHA:
            raise GateError('installed APK digest mismatch')

    def focus(self):
        # API 35 DisplayContent.dump emits mCurrentFocus; dumpWindowsLocked does not.
        require_focus(self.device('shell','dumpsys','window','displays'))

    def nodes(self):
        self.focus()
        self.device('shell','uiautomator','dump','/sdcard/qa-artemis.xml',timeout=20)
        xml = self.device('exec-out','cat','/sdcard/qa-artemis.xml')
        if len(xml)>500000 or '<!DOCTYPE' in xml or '<!ENTITY' in xml:
            raise GateError('invalid UI tree')
        return list(ET.fromstring(xml).iter('node'))

    def wait(self, predicate, timeout=25, *, stage):
        deadline=time.monotonic()+timeout
        last_reason="no observation"
        while time.monotonic()<deadline:
            try:
                return predicate(self.nodes())
            except GateError as e:
                # GateError messages contain only fixed labels and numeric counts.
                last_reason=str(e)
                time.sleep(0.4)
            except ET.ParseError:
                last_reason='malformed UI XML'
                time.sleep(0.4)
            except subprocess.TimeoutExpired:
                raise GateError(stage+': bounded ADB observation timed out') from None
        raise GateError(stage+': timed out waiting for exact lab UI evidence: '+last_reason)

    def tap(self,*,text=None,cls=None,stage):
        x,y=self.wait(lambda nodes:tap_point(nodes,text=text,cls=cls),stage=stage)
        self.focus()
        self.device('shell','input','tap',str(x),str(y))

    def launch_grim(self):
        self.device('shell','am','start','-W','-n',COMPONENT,timeout=25)
        self.tap(text='Chat with Grim',stage='launch_button')
        self.wait(lambda n:_node(n,cls='android.widget.EditText'),stage='chat_input_ready')

    def command(self,value):
        encoded={'/memory':'/memory','/remember lab = blue teapot':'/remember%slab%s=%sblue%steapot'}[value]
        self.tap(cls='android.widget.EditText',stage='command_input')
        self.focus()
        self.device('shell','input','text',encoded)
        self.wait(lambda n:_node(n,text=value,cls='android.widget.EditText'),stage='command_text_exact')
        self.tap(text='Run locally',stage='local_submit')

    def stop(self):
        self.device('shell','am','force-stop',PACKAGE)
        if self.device('shell','pidof',PACKAGE,allow_missing=True).strip():
            raise GateError('lab process still running')


def run(lab, apk, asserted):
    lab.preflight(); asserted.append('isolated_emulator')
    lab.install(apk); asserted.append('verified_apk')
    lab.launch_grim()
    lab.command('/memory')
    lab.wait(lambda n:_node(n,text=EMPTY_MEMORY),stage='initial_memory'); asserted.append('initial_memory_empty')
    lab.command('/remember lab = blue teapot')
    lab.wait(lambda n:_node(n,text='Saved locally under lab. Use /forget lab to remove it.'),stage='save_ack'); asserted.append('save_acknowledged')
    lab.stop(); asserted.append('process_stopped')
    lab.launch_grim(); lab.command('/memory')
    lab.wait(assert_memory,stage='restart_memory'); asserted.append('restart_memory_exact')
    require_packages(lab.device('shell','pm','list','packages','-3'),installed=True)
    asserted.append('daily_app_absent')


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--archive',type=Path,required=True)
    p.add_argument('--apk',type=Path,required=True)
    p.add_argument('--adb',type=Path,required=True)
    p.add_argument('--observer-python',type=Path)
    args=p.parse_args(); asserted=[]
    try:
        require_loopback([name for _,name in socket.if_nameindex()],Path('/proc/net/route').read_text())
        if any(os.environ.get(k) for k in ('ADB_SERVER_SOCKET','ANDROID_ADB_SERVER_ADDRESS','ANDROID_ADB_SERVER_PORT','GH_TOKEN','GITHUB_TOKEN','GOOGLE_API_KEY','OPENAI_API_KEY')):
            raise GateError('unexpected device routing or credentials in isolated process')
        extract(args.archive,args.apk)
        lab=Lab(args.adb)
        run(lab,args.apk,asserted)
        print(json.dumps(receipt(asserted,'pass'),sort_keys=True))
    except (GateError, OSError, subprocess.TimeoutExpired, zipfile.BadZipFile, ET.ParseError) as e:
        print(json.dumps(receipt(asserted,'fail' if asserted else 'not_run'),sort_keys=True))
        # Do not emit raw screen text, shell stderr, environment, or sensitive paths.
        print('QA baseline stopped: '+(str(e) if isinstance(e,GateError) else type(e).__name__))
        return 1
    try:
        print(json.dumps(run_negative_control(lab),sort_keys=True))
    except (GateError, OSError, subprocess.TimeoutExpired, ET.ParseError) as e:
        print(json.dumps(negative_control_receipt('fail'),sort_keys=True))
        print('QA negative control stopped: '+(str(e) if isinstance(e,GateError) else type(e).__name__))
        return 1
    if args.observer_python is not None:
        try:
            print(json.dumps(run_observer(lab,args.observer_python),sort_keys=True))
        except (GateError,OSError,subprocess.TimeoutExpired) as e:
            print('ARTEMIS capture primitive stopped: '+(str(e) if isinstance(e,GateError) else type(e).__name__))
            return 1
    return 0


if __name__=='__main__': raise SystemExit(main())
