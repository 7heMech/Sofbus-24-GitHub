"""A local copy of the servers of the application, with the delays of a mobile network.

The site answers as fast as the real one did on 28.12.2026 (90 ms for the cookies, 210 ms for the
arrivals). Every byte is also delayed by the network: one round trip for a new connection and half
a round trip in each direction, so the number of round trips costs as much as on a phone."""
import asyncio, json, os, ssl, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ARRIVALS = json.load(open(HERE + '/data/arrivals.json'))
FEW = dict(list(ARRIVALS.items())[:5])
DATABASE = open(sys.argv[1], 'rb').read()
IMAGE = open(sys.argv[2], 'rb').read()
LOG = open(sys.argv[3], 'a', buffering=1)
net = {'rtt': 50, 'mbit': 20, 'version': 0}
CONFIG = '''<?xml version="1.0" encoding="UTF-8"?>
<Configuration><NewVersionCode>57</NewVersionCode><NewVersionName>4.4.2</NewVersionName>
<NewSofbus24DBVersion>%d</NewSofbus24DBVersion><NewStationsDBVersion>1</NewStationsDBVersion>
<NewVehiclesDBVersion>1</NewVehiclesDBVersion></Configuration>'''


def log(*parts):
    print('%.3f' % time.time(), *parts, file=LOG)


async def answer(path, body):
    if path.startswith('/bg/get-envs'):
        await asyncio.sleep(0.09)
        return 'application/json', b'{"DOCS_URL":"https:\\/\\/webportal.sofiatraffic.bg\\/"}', \
            ['XSRF-TOKEN=abc%3D; Max-Age=7200; path=/', 'sofia_traffic_session=abc; Max-Age=7200; path=/']
    if path.startswith('/bg/trip/getVirtualTable'):
        await asyncio.sleep(0.21)
        stop = json.loads(body).get('stop', '')
        return 'application/json', json.dumps(ARRIVALS if stop == '1287' else FEW).encode(), []
    if path.startswith('/configuration.xml'):
        return 'text/plain', (CONFIG % net['version']).encode(), []
    if path.startswith('/sofbus24.db'):
        return 'application/octet-stream', DATABASE, []
    if path.startswith('/cbk'):
        await asyncio.sleep(0.05)
        return 'image/jpeg', IMAGE, []
    return 'text/plain', b'', []


async def http(reader, writer):
    try:
        while True:
            line = await reader.readline()
            if not line:
                break
            method, path, _ = line.decode().split()
            length = 0
            while True:
                header = (await reader.readline()).decode().strip().lower()
                if not header:
                    break
                if header.startswith('content-length:'):
                    length = int(header.split(':')[1])
            body = await reader.readexactly(length) if length else b''
            log('REQUEST', method, path, body.decode())
            kind, data, cookies = await answer(path, body)
            head = 'HTTP/1.1 200 OK\r\nContent-Type: %s\r\nContent-Length: %d\r\nConnection: keep-alive\r\n' % (kind, len(data))
            head += ''.join('Set-Cookie: %s\r\n' % c for c in cookies)
            writer.write(head.encode() + b'\r\n' + data)
            await writer.drain()
    except Exception as e:
        log('ERROR', repr(e))
    finally:
        writer.close()


async def pump(reader, writer, first):
    queue = asyncio.Queue(64)

    async def send():
        free = 0
        while True:
            due, data = await queue.get()
            now = time.monotonic()
            free = max(due, free, now) + (len(data) * 8 / (net['mbit'] * 1e6))
            await asyncio.sleep(max(0, free - now))
            if data is None or not data:
                break
            writer.write(data)
            await writer.drain()
        try:
            writer.write_eof() if writer.can_write_eof() else writer.close()
        except Exception:
            pass
    task = asyncio.ensure_future(send())
    try:
        while True:
            data = await reader.read(16384)
            await queue.put((max(time.monotonic(), first) + net['rtt'] / 2000, data))
            if not data:
                break
    except Exception:
        await queue.put((0, b''))
    try:
        await task
    except Exception:
        pass
    writer.close()


def network(port):
    async def connected(reader, writer):
        log('CONNECTION', port)
        up_reader, up_writer = await asyncio.open_connection('127.0.0.1', port + 1000)
        # The connection itself takes one round trip
        first = time.monotonic() + net['rtt'] / 1000
        await asyncio.gather(pump(reader, up_writer, first), pump(up_reader, writer, 0))
    return connected


async def control(reader, writer):
    line = (await reader.readline()).decode().split()
    for pair in line[1].partition('?')[2].split('&'):
        if '=' in pair:
            name, value = pair.split('=')
            net[name] = float(value)
    log('NETWORK', net)
    writer.write(b'HTTP/1.0 200 OK\r\n\r\n' + json.dumps(net).encode())
    await writer.drain()
    writer.close()


async def main():
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(HERE + '/data/mock.pem', HERE + '/data/mock.key')
    for port in (8443, 8444, 8445):
        await asyncio.start_server(http, '127.0.0.1', port + 1000, ssl=tls)
        await asyncio.start_server(network(port), '0.0.0.0', port)
    await asyncio.start_server(control, '127.0.0.1', 8440)
    log('READY')
    await asyncio.Event().wait()

if __name__ == '__main__':
    asyncio.run(main())
