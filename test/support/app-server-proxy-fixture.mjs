// Isolated transport fixture. It never locates the user's desktop or home.
import net from 'node:net';
const socket = net.createConnection({ host: '127.0.0.1', port: Number(process.argv[2]) });
socket.on('error', () => process.exit(1));
socket.on('end', () => process.exit(0));
socket.pipe(process.stdout);
process.stdin.pipe(socket);
