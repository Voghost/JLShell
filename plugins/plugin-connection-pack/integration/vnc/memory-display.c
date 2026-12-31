/* Developer-only LibVNCServer fixture. Input stays here and the screen is an in-memory pattern. */
#include <arpa/inet.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <rfb/rfb.h>

#define WIDTH 164
#define HEIGHT 99

static uint32_t pixels[HEIGHT][WIDTH];
static int pressed, lifted, clicked, released, pasted;

static void key(rfbBool down, rfbKeySym code, rfbClientPtr client) {
    if (code == 'A') {
        if (down) pressed = 1;
        else if (pressed) lifted = 1;
    }
}

static void motion(int mask, int x, int y, rfbClientPtr client) {
    if (x == 27 && y == 38) {
        if (mask == 1) clicked = 1;
        else if (mask == 0 && clicked) released = 1;
    }
}

static void cut(char *data, int len, rfbClientPtr client) {
    if (len == 8 && !memcmp(data, "VNC test", 8)) pasted = 1;
}

static uint32_t pack(rfbPixelFormat format, int rgb) {
    return (((rgb >> 16) & 255) << format.redShift)
         | (((rgb >> 8) & 255) << format.greenShift)
         | ((rgb & 255) << format.blueShift);
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);
    alarm(15);
    char *minor = getenv("JLSHELL_RFB_MINOR");
    char *passwords[] = {getenv("JLSHELL_VNC_TEST_SECRET"), NULL};
    if (!minor || (!passwords[0] && !getenv("JLSHELL_RFB_TEST_NO_AUTH"))) return 1;

    rfbScreenInfoPtr server = rfbGetScreen(&argc, argv, WIDTH, HEIGHT, 8, 3, 4);
    if (!server) return 2;
    server->listenInterface = htonl(INADDR_LOOPBACK);
    server->ipv6port = 0;
    server->httpPort = 0;
    server->udpPort = 0;
    server->autoPort = TRUE;
    server->desktopName = "Synthetic test pattern";
    server->frameBuffer = (char *) pixels;
    server->setXCutText = cut;
    server->kbdAddEvent = key;
    server->ptrAddEvent = motion;
    if (passwords[0]) {
        server->authPasswdData = passwords;
        server->passwordCheck = rfbCheckPasswordByList;
        server->authPasswdFirstViewOnly = 1;
    }
    rfbSetProtocolVersion(server, 3, atoi(minor));
    for (int y = 0; y < HEIGHT; ++y) {
        for (int x = 0; x < WIDTH; ++x) {
            int rgb = x < 96 ? (x > 30 && x < 40 && y > 20 && y < 65 ? 0x4caad1 : 0x27609c)
                             : (x * 7913 + y * 314159) & 0xffffff;
            pixels[y][x] = pack(server->serverFormat, rgb);
        }
    }
    rfbSetCursor(server, NULL);
    rfbInitServer(server);
    if (server->listenSock < 0) return 3;

    struct sockaddr_in local;
    socklen_t length = sizeof(local);
    if (getsockname(server->listenSock, (struct sockaddr *) &local, &length)
            || ntohl(local.sin_addr.s_addr) != INADDR_LOOPBACK) return 4;
    printf("%d\n", server->port);
    fflush(stdout);

    int sent = 0;
    while (rfbIsActive(server)) {
        rfbProcessEvents(server, 10000);
        if (!sent && lifted && released && pasted) {
            pixels[80][64] = pack(server->serverFormat, 0xabc123);
            rfbMarkRectAsModified(server, 64, 80, 65, 81);
            rfbSendServerCutText(server, "ack", 3);
            sent = 1;
        }
        if (sent && !server->clientHead) break;
    }
    rfbShutdownServer(server, TRUE);
    rfbScreenCleanup(server);
    return sent ? 0 : 5;
}
