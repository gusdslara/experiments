package main

import (
	"bytes"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"net/http"
	"os"
	"slices"
	"sync"
	"sync/atomic"
	"time"
)

type Result struct {
	Name        string  `json:"name"`
	Concurrency int     `json:"concurrency"`
	DurationSec float64 `json:"duration_sec"`
	TotalReqs   int64   `json:"total_reqs"`
	OK          int64   `json:"ok"`
	Status429   int64   `json:"status_429_503"`
	Errors      int64   `json:"errors"`
	RPS         float64 `json:"rps"`
	AvgMs       float64 `json:"avg_ms"`
	P50Ms       float64 `json:"p50_ms"`
	P95Ms       float64 `json:"p95_ms"`
	P99Ms       float64 `json:"p99_ms"`
	MaxMs       float64 `json:"max_ms"`
}

func pct(sorted []float64, p float64) float64 {
	if len(sorted) == 0 {
		return 0
	}
	idx := int(float64(len(sorted)-1) * p)
	if idx >= len(sorted) {
		idx = len(sorted) - 1
	}
	return sorted[idx]
}

func runScenario(client *http.Client, name, method, url string, body []byte, conc int, duration time.Duration, warmup time.Duration) Result {
	doReq := func() (int, time.Duration, error) {
		var r io.Reader
		if len(body) > 0 {
			r = bytes.NewReader(body)
		}
		req, err := http.NewRequest(method, url, r)
		if err != nil {
			return 0, 0, err
		}
		if len(body) > 0 {
			req.Header.Set("Content-Type", "application/json")
		}
		start := time.Now()
		resp, err := client.Do(req)
		if err != nil {
			return 0, time.Since(start), err
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		_ = resp.Body.Close()
		return resp.StatusCode, time.Since(start), nil
	}

	// Warmup
	if warmup > 0 {
		stop := time.Now().Add(warmup)
		var wg sync.WaitGroup
		wg.Add(min(conc, 8))
		for range min(conc, 8) {
			go func() {
				defer wg.Done()
				for time.Now().Before(stop) {
					_, _, _ = doReq()
				}
			}()
		}
		wg.Wait()
	}

	var okCount, shedCount, errCount atomic.Int64
	mu := sync.Mutex{}
	latencies := make([]float64, 0, 10000)

	startAll := time.Now()
	deadline := startAll.Add(duration)
	var wg sync.WaitGroup
	wg.Add(conc)
	for range conc {
		go func() {
			defer wg.Done()
			local := make([]float64, 0, 512)
			for time.Now().Before(deadline) {
				code, d, err := doReq()
				ms := float64(d.Microseconds()) / 1000.0
				if err != nil {
					errCount.Add(1)
					continue
				}
				if code >= 200 && code < 300 {
					okCount.Add(1)
					local = append(local, ms)
				} else if code == 429 || code == 503 || code == 504 {
					shedCount.Add(1)
					local = append(local, ms)
				} else {
					errCount.Add(1)
				}
			}
			mu.Lock()
			latencies = append(latencies, local...)
			mu.Unlock()
		}()
	}
	wg.Wait()
	elapsed := time.Since(startAll).Seconds()

	slices.Sort(latencies)
	var sum float64
	for _, v := range latencies {
		sum += v
	}
	avg := 0.0
	if len(latencies) > 0 {
		avg = sum / float64(len(latencies))
	}
	ok := okCount.Load()
	shed := shedCount.Load()
	errs := errCount.Load()
	total := ok + shed + errs
	return Result{
		Name:        name,
		Concurrency: conc,
		DurationSec: elapsed,
		TotalReqs:   total,
		OK:          ok,
		Status429:   shed,
		Errors:      errs,
		RPS:         float64(ok) / elapsed,
		AvgMs:       avg,
		P50Ms:       pct(latencies, 0.50),
		P95Ms:       pct(latencies, 0.95),
		P99Ms:       pct(latencies, 0.99),
		MaxMs:       pct(latencies, 1.00),
	}
}

func main() {
	base := flag.String("base", "http://127.0.0.1:8080", "base URL")
	durSec := flag.Int("dur", 6, "seconds per scenario")
	warmSec := flag.Int("warm", 2, "warmup seconds")
	flag.Parse()

	transport := &http.Transport{
		MaxIdleConns:        512,
		MaxIdleConnsPerHost: 512,
		MaxConnsPerHost:     512,
		IdleConnTimeout:     60 * time.Second,
	}
	client := &http.Client{
		Transport: transport,
		Timeout:   10 * time.Second,
	}

	dur := time.Duration(*durSec) * time.Second
	warm := time.Duration(*warmSec) * time.Second

	postBody := []byte(`{"title":"Bench task","description":"Load test payload","priority":"HIGH"}`)

	type spec struct {
		name   string
		method string
		path   string
		body   []byte
		conc   int
	}
	specs := []spec{
		{"stats-cached-c32", "GET", "/api/v1/tasks/stats", nil, 32},
		{"stats-raw-c32", "GET", "/api/v1/tasks/stats/raw", nil, 32},
		{"keyset-c32", "GET", "/api/v1/tasks/keyset?size=20", nil, 32},
		{"list-offset-c32", "GET", "/api/v1/tasks?status=ACTIVE&sortBy=PRIORITY&sortDir=DESC&page=0&size=20", nil, 32},
		{"get-by-id-c32", "GET", "/api/v1/tasks/1000", nil, 32},
		{"keyset-c96-overload", "GET", "/api/v1/tasks/keyset?size=20", nil, 96},
		{"post-create-c16", "POST", "/api/v1/tasks", postBody, 16},
	}

	results := make([]Result, 0, len(specs))
	for _, s := range specs {
		r := runScenario(client, s.name, s.method, *base+s.path, s.body, s.conc, dur, warm)
		results = append(results, r)
		fmt.Fprintf(os.Stderr, "%-22s c=%-3d ok=%-7d shed=%-5d err=%-3d rps=%8.1f avg=%6.2fms p50=%6.2fms p95=%6.2fms p99=%6.2fms max=%6.2fms\n",
			r.Name, r.Concurrency, r.OK, r.Status429, r.Errors, r.RPS, r.AvgMs, r.P50Ms, r.P95Ms, r.P99Ms, r.MaxMs)
	}
	enc := json.NewEncoder(os.Stdout)
	enc.SetIndent("", "  ")
	_ = enc.Encode(results)
}
