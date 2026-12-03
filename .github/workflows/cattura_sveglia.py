import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = 'it.davidemiocic.sveglia'


def adb(*args):
    return subprocess.check_output(['adb', *map(str, args)])


def hierarchy():
    adb('shell', 'uiautomator', 'dump', '/sdcard/sveglia-ui.xml')
    return ET.fromstring(adb('exec-out', 'cat', '/sdcard/sveglia-ui.xml'))


def tap(label, optional=False):
    for node in hierarchy().iter('node'):
        if node.get('package') != PACKAGE or node.get('clickable') != 'true':
            continue
        if label.casefold() in node.get('text', '').casefold():
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds', '')))
            adb('shell', 'input', 'tap', (x1 + x2) // 2, (y1 + y2) // 2)
            return True
    if not optional:
        raise RuntimeError(f'Controllo non trovato: {label}')
    return False


def capture(filename, expected):
    time.sleep(0.7)
    labels = [node.get('text', '') for node in hierarchy().iter('node') if node.get('package') == PACKAGE]
    if not any(expected.casefold() in label.casefold() for label in labels):
        raise RuntimeError(f'Schermata non confermata: {expected}')
    Path('screenshots', filename).write_bytes(adb('exec-out', 'screencap', '-p'))


tap('Nuova sveglia')
capture('01-sveglie.png', 'Salva')
adb('shell', 'input', 'keyevent', 4)
tap('Timer')
capture('02-timer.png', 'Azzera')
tap('Cronometro')
tap('Avvia')
tap('Giro')
capture('03-cronometro.png', 'Giro 1')
