// Static Linux amd64 AVD test process. No Android application changes.
package main

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"fmt"
	lk "github.com/livekit/server-sdk-go/v2"
	"github.com/pion/webrtc/v4"
	"github.com/pion/webrtc/v4/pkg/media"
	"log"
	"net"
	"os"
	"sync/atomic"
	"time"
)

type lease struct{ URL, Token string }

func check(ok bool, stage string) {
	if !ok {
		fmt.Println("FAIL", stage)
		os.Exit(1)
	}
}

type safeLog struct{}

func (safeLog) Write(p []byte) (int, error) {
	fmt.Fprintln(os.Stderr, "LiveKit SDK diagnostic (details redacted)")
	return len(p), nil
}
func main() {
	log.SetOutput(safeLog{})
	time.AfterFunc(95*time.Second, func() { check(false, "deadline") })
	os.Setenv("SSL_CERT_FILE", "/data/local/tmp/nexa-p2/ca.pem")
	net.DefaultResolver = &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, addr string) (net.Conn, error) {
		return (&net.Dialer{}).DialContext(ctx, "udp", "10.0.2.3:53")
	}}
	var inputs []lease
	check(json.NewDecoder(os.Stdin).Decode(&inputs) == nil && len(inputs) == 2, "stdin")
	var gotAudio, gotVideo, sent atomic.Int64
	var rooms [2]*lk.Room
	var dropped [2]atomic.Bool
	for i, l := range inputs {
		check(l.URL == "wss://nexa-stage.test:446" && l.Token != "", "lease")
		cb := lk.NewRoomCallback()
		cb.OnDisconnected = func() { dropped[i].Store(true) }
		if i == 1 {
			cb.OnTrackSubscribed = func(t *webrtc.TrackRemote, _ *lk.RemoteTrackPublication, _ *lk.RemoteParticipant) {
				go func() {
					for {
						pkt, _, err := t.ReadRTP()
						if err != nil {
							return
						}
						if t.Kind() == webrtc.RTPCodecTypeAudio && len(pkt.Payload) > 0 {
							gotAudio.Add(1)
						}
						if t.Kind() == webrtc.RTPCodecTypeVideo && pkt.Marker && len(pkt.Payload) > 1 {
							gotVideo.Add(1)
						}
					}
				}()
			}
		}
		r, err := lk.ConnectToRoomWithToken(l.URL, l.Token, cb)
		check(err == nil, "signal")
		rooms[i] = r
		defer r.Disconnect()
	}
	publish := func(mime, name string, rate uint32, ch uint16) *webrtc.TrackLocalStaticSample {
		t, err := webrtc.NewTrackLocalStaticSample(webrtc.RTPCodecCapability{MimeType: mime, ClockRate: rate, Channels: ch}, name, "probe")
		check(err == nil, "track")
		_, err = rooms[0].LocalParticipant.PublishTrack(t, &lk.TrackPublicationOptions{Name: name, VideoWidth: 160, VideoHeight: 120})
		check(err == nil, "publish-"+name)
		return t
	}
	audio := publish(webrtc.MimeTypeOpus, "audio", 48000, 2)
	video := publish(webrtc.MimeTypeVP8, "video", 90000, 0)
	// Synthetic 160x120 blue VP8 keyframe from a solid-color lossy WebP payload.
	frame, _ := hex.DecodeString("9007009d012aa00078003e6d369949a42322a1206800800d89696ee17549700000ee875549b2621d5526c98875549b2621d5526c98875549b2621d5526c98875549b26160000feff7dd9ffffe407ffe407ffe407ffc80fffe2177b20300000000000")
	ticker := time.NewTicker(20 * time.Millisecond)
	defer ticker.Stop()
	go func() {
		for range ticker.C {
			if dropped[0].Load() {
				return
			}
			if audio.WriteSample(media.Sample{Data: []byte{0xf8, 0xff, 0xfe}, Duration: 20 * time.Millisecond}) != nil {
				return
			}
			if sent.Add(1)%5 == 0 && video.WriteSample(media.Sample{Data: frame, Duration: 100 * time.Millisecond}) != nil {
				return
			}
		}
	}()
	for gotAudio.Load() < 25 || gotVideo.Load() < 5 {
		time.Sleep(30 * time.Millisecond)
	}
	check(!dropped[1].Load(), "early-disconnect")
	fmt.Println("READY")
	for !dropped[1].Load() {
		time.Sleep(50 * time.Millisecond)
	}
	time.Sleep(400 * time.Millisecond)
	a, v, n := gotAudio.Load(), gotVideo.Load(), sent.Load()
	time.Sleep(time.Second)
	check(!dropped[0].Load() && rooms[0].ConnectionState() == lk.ConnectionStateConnected && a == gotAudio.Load() && v == gotVideo.Load() && sent.Load() > n+25, "retire")
	fmt.Println("CUTOFF", a, v, sent.Load()-n)
	for !dropped[0].Load() {
		time.Sleep(50 * time.Millisecond)
	}
	fmt.Println("ROOM_CLOSED")
}
