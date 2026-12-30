#!/usr/bin/env python3
"""Pinned upstream capture primitive only; never start ARTEMIS MCP or agent.

Called from the isolated emulator runner after the independent memory test.
No screenshots are saved or emitted. OS network namespace is the primary
egress barrier; the Python audit hook is a supplementary fail-closed tripwire.
"""
from __future__ import annotations
import hashlib
import json
import os
from pathlib import Path
import re
import socket
import sys
import warnings

UPSTREAM='351ca8422f7b5b54e80a9c1ce03a222e02415b6b'
LOCK_SHA='2c63863dd5827482d7e206a887219c6438ce61dc494d9cc596f862378decc19a'
SERIAL='emulator-5554'
DENY_EVENTS=frozenset(('socket.connect','socket.bind','socket.sendto','socket.sendmsg','socket.getaddrinfo','socket.gethostbyname','os.system','os.exec','os.posix_spawn','os.fork','os.forkpty','pty.spawn'))

class CaptureGuard:
    def __init__(self, adb):
        self.expected=[adb,'-H','127.0.0.1','-P','5037','-s',SERIAL,'exec-out','screencap','-p']
        self.armed=False
        self.captures=0
        self.denied=0
        self.denied_event='none'

    def __call__(self,event,args):
        if event=='subprocess.Popen':
            if self.armed and self.captures==0 and len(args)==4 and args[0]==self.expected[0] and isinstance(args[1],(list,tuple)) and list(args[1])==self.expected and args[3] is None:
                self.captures+=1
                return
        elif event not in DENY_EVENTS:
            return
        self.denied+=1
        if self.denied_event=='none': self.denied_event=event
        raise PermissionError('observer operation denied')

class NoHelper:
    def attach(self,*args,**kwargs):
        raise PermissionError('helper session forbidden')

def receipt(width,height,digest):
    if not (0<width<=4096 and 0<height<=4096 and re.fullmatch('[0-9a-f]{64}',digest)):
        raise ValueError('invalid capture evidence')
    return {'schema':1,'mode':'artemis_capture_primitive','upstream_revision':UPSTREAM,
            'serial':SERIAL,'observer':'pass','artemis_engine':'not_run','width':width,
            'height':height,'pixel_sha256':digest,'release_eligible':False}

STAGES=frozenset(('namespace','credentials','paths','lock','import','constructor','capture','decode','receipt'))

def failure_receipt(stage,exc,guard):
    return {'schema':1,'mode':'artemis_capture_primitive','upstream_revision':UPSTREAM,
            'serial':SERIAL,'observer':'fail','artemis_engine':'not_run',
            'reason_type':type(exc).__name__,'stage':stage if stage in STAGES else 'unknown',
            'denied_event':guard.denied_event if guard else 'none',
            'captures':guard.captures if guard else 0,'denied_count':guard.denied if guard else 0,
            'release_eligible':False}

def main():
    stage='namespace'; guard=None
    try:
        if [name for _,name in socket.if_nameindex()]!=['lo']:
            raise PermissionError('not isolated')
        stage='credentials'
        if any(os.environ.get(k) for k in ('GH_TOKEN','GITHUB_TOKEN','GOOGLE_API_KEY','OPENAI_API_KEY','ANTHROPIC_API_KEY','ADB_SERVER_SOCKET','ANDROID_ADB_SERVER_ADDRESS')):
            raise PermissionError('unexpected credentials or routing')
        stage='paths'
        repo=Path(os.environ['QA_ARTEMIS_ROOT']).resolve(strict=True)
        adb=str((Path(os.environ['ANDROID_SDK_ROOT'])/'platform-tools/adb').resolve(strict=True))
        stage='lock'
        if hashlib.sha256((repo/'uv.lock').read_bytes()).hexdigest()!=LOCK_SHA:
            raise ValueError('upstream lock mismatch')
        os.environ.update({'ARTEMIS_ADB_PATH':adb,'ADB_HOST':'127.0.0.1','ADB_PORT':'5037',
                           'ARTEMIS_HELPER_AUTO_INSTALL':'false','ARTEMIS_CLOUD_MODE':'0',
                           'ARTEMIS_APP_DIR':str(Path(os.environ['HOME'])/'artemis-state'),
                           'ARTEMIS_TRACES_DIR':str(Path(os.environ['HOME'])/'artemis-traces'),
                           'ARTEMIS_IPC_PORT':'','POSTHOG_DISABLED':'true'})
        sys.path[:0]=[str(repo),str(repo/'packages/artemis-client/src')]
        guard=CaptureGuard(adb)
        sys.addaudithook(guard)
        # Import is unmodified upstream. Do not call _get_controller, connect,
        # get_screen_data or any helper/UIAutomator2/hierarchy/agent entrypoint.
        stage='import'
        from artemis.clients.accessibility_client import AccessibilityClient
        import inspect
        if Path(inspect.getfile(AccessibilityClient)).resolve()!=repo/'artemis/clients/accessibility_client.py':
            raise ValueError('unexpected upstream import')
        if guard.denied or guard.captures:
            raise PermissionError('unexpected import operation')
        stage='constructor'
        client=AccessibilityClient(SERIAL,manager=NoHelper(),provision_on_connect=False)
        stage='capture'
        guard.armed=True
        with warnings.catch_warnings():
            warnings.simplefilter('error')
            image=client.get_screenshot()
            guard.armed=False
            if image is None or guard.captures!=1 or guard.denied or client._session is not None:
                raise ValueError('unexpected capture behavior')
            stage='decode'
            try:
                if not (0<image.width<=4096 and 0<image.height<=4096):
                    raise ValueError('invalid capture dimensions')
                image.load()
                rgb=image.convert('RGB')
                try:
                    if all(lo==hi for lo,hi in rgb.getextrema()):
                        raise ValueError('blank capture')
                    result=receipt(rgb.width,rgb.height,hashlib.sha256(rgb.tobytes()).hexdigest())
                finally:
                    rgb.close()
            finally:
                image.close()
        stage='receipt'
        print(json.dumps(result,sort_keys=True))
        return 0
    except Exception as exc:
        # No raw exception text, environment, screen data or upstream logs.
        print(json.dumps(failure_receipt(stage,exc,guard),sort_keys=True))
        return 1

if __name__=='__main__': raise SystemExit(main())
