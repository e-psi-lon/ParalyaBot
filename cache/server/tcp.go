package server

import (
	"bufio"
	"context"
	"errors"
	"io"
	"log/slog"
	"net"
	"os"
	"paralyabot-cache/cache"
	"paralyabot-cache/executor"
	"paralyabot-cache/redis"
	"paralyabot-cache/resp"
	"runtime/debug"
	"sync"
	"sync/atomic"
	"time"
)

const (
	minAcceptBackoff = 5 * time.Millisecond
	maxAcceptBackoff = 1 * time.Second
)

func nextAcceptBackoff(current time.Duration) time.Duration {
	if current <= 0 {
		return minAcceptBackoff
	}
	next := current * 2
	if next > maxAcceptBackoff || next <= 0 { // guard against overflow
		return maxAcceptBackoff
	}
	return next
}

var closeOnce sync.Once

func Serve(ctx context.Context, c *cache.Cache, address string) error {
	listener, err := (&net.ListenConfig{}).Listen(ctx, "tcp", address)
	if err != nil {
		slog.Error("failed to listen", "address", address, "error", err)
		return err
	}
	closeListener := func() {
		closeOnce.Do(func() {
			if err := listener.Close(); err != nil &&
				!errors.Is(err, net.ErrClosed) {
				slog.Error("error closing listener", "error", err)
			}
		})
	}

	defer closeListener()

	go func() {
		<-ctx.Done()
		closeListener()
	}()
	slog.Info("cache server listening", "address", listener.Addr())
	clients := executor.NewClients()
	var ids atomic.Int64
	var acceptErrBackoff time.Duration

	for {
		connection, err := listener.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return nil
			}
			acceptErrBackoff = nextAcceptBackoff(acceptErrBackoff)
			slog.Warn("accept error; backing off", "error", err, "backoff", acceptErrBackoff)
			time.Sleep(acceptErrBackoff)
			continue
		}
		acceptErrBackoff = 0
		go handleConnection(connection, c, clients, &ids)
	}
}

func handleConnection(connection net.Conn, c *cache.Cache, clients *executor.Clients, ids *atomic.Int64) {
	id := ids.Add(1)
	defer func() {
		if recovered := recover(); recovered != nil {
			slog.Error("connection recovered panic", "conn_id", id, "panic", recovered)
			_, _ = os.Stderr.Write(debug.Stack())
		}
	}()
	defer func() {
		if err := connection.Close(); err != nil {
			slog.Warn("connection close error", "conn_id", id, "error", err)
		}
	}()
	clients.Set(id, executor.ClientInfo{ID: id})
	defer clients.Remove(id)
	defer slog.Debug("connection closed", "conn_id", id)
	slog.Debug("connection accepted", "conn_id", id, "remote", connection.RemoteAddr())
	reader, writer := bufio.NewReader(connection), bufio.NewWriter(connection)
	requestCount := 0
	debugEnabled := slog.Default().Enabled(context.Background(), slog.LevelDebug)
	for {
		fields, err := resp.ReadRequest(reader)
		if err != nil {
			if errors.Is(err, io.EOF) {
				slog.Debug("connection reached EOF", "conn_id", id, "requests", requestCount)
			} else {
				slog.Warn("connection read request error", "conn_id", id, "error", err)
				_ = writeAndFlush(id, writer, redis.GenericError("invalid request"), "protocol error reply")
			}
			return
		}
		command, err := redis.Interpret(fields)
		nextRequestCount := requestCount + 1
		if err != nil {
			slog.Debug("connection request rejected", "conn_id", id, "request", nextRequestCount, "error", err)
			_ = writeAndFlush(id, writer, errorReplyForInterpret(err), "parse error reply")
			continue
		}
		requestCount = nextRequestCount
		var started time.Time
		if debugEnabled {
			started = time.Now()
			slog.Debug("request started", "conn_id", id, "request", requestCount, "command", command.Verb, "args", len(command.Args))
		}
		reply := executor.Execute(&command, c, id, clients)
		if writeErr := writeAndFlush(id, writer, reply, "reply"); writeErr != nil {
			return
		}
		if debugEnabled {
			slog.Debug("request completed", "conn_id", id, "request", requestCount, "command", command.Verb, "duration", time.Since(started))
		}
	}
}
