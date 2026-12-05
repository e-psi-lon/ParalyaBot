package main

import (
	"bufio"
	"context"
	"io"
	"log/slog"
	"net"
	"os"
	"strings"
	"syscall"
	"time"

	"os/signal"
	"paralyabot-cache/cache"
	"paralyabot-cache/resp"
	"paralyabot-cache/server"
)

const (
	port    = ":6379"
	timeout = 500 * time.Millisecond
)

func main() {
	if len(os.Args) > 1 && os.Args[1] == "-healthcheck" {
		os.Exit(runHealthCheck())
	}
	configureLogging()
	slog.Info("Starting ParalyaBot cache")
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	c := cache.NewCache()
	defer c.Stop()
	if err := server.Serve(ctx, c, port); err != nil {
		slog.Error("cache server stopped", "error", err)
		return
	}
}

func parseLogLevel(raw string) (slog.Level, error) {
	value := strings.TrimSpace(raw)
	if value == "" {
		return slog.LevelInfo, nil
	}
	var level slog.Level
	if err := level.UnmarshalText([]byte(value)); err != nil {
		return slog.LevelInfo, err
	}
	return level, nil
}

func newLogger(w io.Writer, level slog.Level) *slog.Logger {
	return slog.New(slog.NewTextHandler(w, &slog.HandlerOptions{Level: level}))
}

func configureLogging() {
	raw := os.Getenv("CACHE_LOG_LEVEL")
	level, err := parseLogLevel(raw)
	slog.SetDefault(newLogger(os.Stderr, level))
	if err != nil {
		slog.Warn("invalid CACHE_LOG_LEVEL; using info", "value", raw, "error", err)
	}
}
func runHealthCheck() int {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()

	var d net.Dialer
	conn, err := d.DialContext(ctx, "tcp", "localhost"+port)
	if err != nil {
		slog.Error("healthcheck dial failed", "error", err)
		return 1
	}
	defer func() {
		if cerr := conn.Close(); cerr != nil {
			slog.Error("healthcheck close failed", "error", cerr)
		}
	}()
	deadline := time.Now().Add(timeout)
	if err := conn.SetDeadline(deadline); err != nil {
		slog.Error("healthcheck setdeadline failed", "error", err)
		return 1
	}

	if _, err := conn.Write(resp.ArrayReply(resp.BulkString([]byte("PING")))); err != nil {
		slog.Error("healthcheck write failed", "error", err)
		return 1
	}

	reader := bufio.NewReader(conn)
	line, err := reader.ReadString('\n')
	if err != nil {
		slog.Error("healthcheck read failed", "error", err)
		return 1
	}

	line = strings.TrimRight(line, "\r\n")
	if line != "+PONG" {
		slog.Error("healthcheck unexpected response", "response", line)
		return 1
	}
	return 0
}
