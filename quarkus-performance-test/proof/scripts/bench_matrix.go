package main

import (
	"bytes"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"math/rand/v2"
	"net/http"
	"os"
	"slices"
	"sync"
	"sync/atomic"
	"time"
)

type ScenarioResult struct {
	Name        string        `json:"name"`
	Concurrency int           `json:"concurrency"`
	DurationSec float64       `json:"duration_sec"`
	TotalReqs   int64         `json:"total_reqs"`
	OK          int64         `json:"ok"`
	StatusMap   map[int]int64 `json:"status_map"`
	NetErrors   int64         `json:"net_errors"`
	RPS         float64       `json:"rps"`
	AvgMs       float64       `json:"avg_ms"`
	P50Ms       float64       `json:"p50_ms"`
	P95Ms       float64       `json:"p95_ms"`
	P99Ms       float64       `json:"p99_ms"`
	MaxMs       float64       `json:"max_ms"`
	Notes       string        `json:"notes,omitempty"`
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

func doHTTP(client *http.Client, method, url string, body []byte) (int, []byte, time.Duration, error) {
	var r io.Reader
	if len(body) > 0 {
		r = bytes.NewReader(body)
	}
	req, err := http.NewRequest(method, url, r)
	if err != nil {
		return 0, nil, 0, err
	}
	if len(body) > 0 {
		req.Header.Set("Content-Type", "application/json")
	}
	start := time.Now()
	resp, err := client.Do(req)
	if err != nil {
		return 0, nil, time.Since(start), err
	}
	data, _ := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	return resp.StatusCode, data, time.Since(start), nil
}

func runLoad(name string, conc int, dur, warm time.Duration, fn func() (int, time.Duration, error)) ScenarioResult {
	if warm > 0 {
		stop := time.Now().Add(warm)
		var wg sync.WaitGroup
		w := min(conc, 8)
		wg.Add(w)
		for range w {
			go func() {
				defer wg.Done()
				for time.Now().Before(stop) {
					_, _, _ = fn()
				}
			}()
		}
		wg.Wait()
	}

	var mu sync.Mutex
	latencies := make([]float64, 0, 8192)
	statusMap := make(map[int]int64)
	var netErr, okCount, total atomic.Int64

	startAll := time.Now()
	deadline := startAll.Add(dur)
	var wg sync.WaitGroup
	wg.Add(conc)
	for range conc {
		go func() {
			defer wg.Done()
			localLat := make([]float64, 0, 256)
			localStatus := make(map[int]int64)
			for time.Now().Before(deadline) {
				code, d, err := fn()
				total.Add(1)
				if err != nil {
					netErr.Add(1)
					continue
				}
				localStatus[code]++
				if code >= 200 && code < 300 {
					okCount.Add(1)
				}
				localLat = append(localLat, float64(d.Microseconds())/1000.0)
			}
			mu.Lock()
			latencies = append(latencies, localLat...)
			for k, v := range localStatus {
				statusMap[k] += v
			}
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
	return ScenarioResult{
		Name:        name,
		Concurrency: conc,
		DurationSec: elapsed,
		TotalReqs:   total.Load(),
		OK:          okCount.Load(),
		StatusMap:   statusMap,
		NetErrors:   netErr.Load(),
		RPS:         float64(okCount.Load()) / elapsed,
		AvgMs:       avg,
		P50Ms:       pct(latencies, 0.50),
		P95Ms:       pct(latencies, 0.95),
		P99Ms:       pct(latencies, 0.99),
		MaxMs:       pct(latencies, 1.00),
	}
}

type TaskResp struct {
	ID      int64  `json:"id"`
	Title   string `json:"title"`
	Version int64  `json:"version"`
}

func runHotRowRace(client *http.Client, base string, targetID int64, waves, conc int) ScenarioResult {
	_, beforeData, _, _ := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), nil)
	var before TaskResp
	_ = json.Unmarshal(beforeData, &before)

	statusMap := make(map[int]int64)
	latencies := make([]float64, 0, waves*conc)
	var mu sync.Mutex
	var netErr, okCount int64

	startAll := time.Now()
	for w := range waves {
		barrier := make(chan struct{})
		var wg sync.WaitGroup
		wg.Add(conc)
		for u := range conc {
			go func(user int) {
				defer wg.Done()
				body := []byte(fmt.Sprintf(`{"title":"Race w%d u%d"}`, w, user))
				<-barrier
				code, _, d, err := doHTTP(client, "PATCH", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), body)
				mu.Lock()
				defer mu.Unlock()
				if err != nil {
					netErr++
					return
				}
				statusMap[code]++
				if code >= 200 && code < 300 {
					okCount++
				}
				latencies = append(latencies, float64(d.Microseconds())/1000.0)
			}(u)
		}
		close(barrier)
		wg.Wait()
	}
	elapsed := time.Since(startAll).Seconds()
	_, afterData, _, _ := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), nil)
	var after TaskResp
	_ = json.Unmarshal(afterData, &after)

	slices.Sort(latencies)
	var sum float64
	for _, v := range latencies {
		sum += v
	}
	avg := 0.0
	if len(latencies) > 0 {
		avg = sum / float64(len(latencies))
	}
	return ScenarioResult{
		Name:        "hot-row-race-50u",
		Concurrency: conc,
		DurationSec: elapsed,
		TotalReqs:   int64(waves * conc),
		OK:          okCount,
		StatusMap:   statusMap,
		NetErrors:   netErr,
		RPS:         float64(waves*conc) / elapsed,
		AvgMs:       avg,
		P50Ms:       pct(latencies, 0.50),
		P95Ms:       pct(latencies, 0.95),
		P99Ms:       pct(latencies, 0.99),
		MaxMs:       pct(latencies, 1.00),
		Notes:       fmt.Sprintf("v%d->v%d (ok=%d)", before.Version, after.Version, okCount),
	}
}

func main() {
	base := flag.String("base", "http://127.0.0.1:8080", "base URL")
	flag.Parse()

	transport := &http.Transport{
		MaxIdleConns:        512,
		MaxIdleConnsPerHost: 512,
		MaxConnsPerHost:     512,
		IdleConnTimeout:     60 * time.Second,
	}
	client := &http.Client{Transport: transport, Timeout: 15 * time.Second}

	dur := 5 * time.Second
	warm := 2 * time.Second
	terms := []string{"quarkus", "svelte", "mutiny", "benchmark", "4200"}
	postBody := []byte(`{"title":"Matrix bench task","description":"Fair 2x2 benchmark payload","priority":"HIGH"}`)
	patchBody := []byte(`{"done":true,"priority":"MEDIUM"}`)

	results := make([]ScenarioResult, 0, 8)
	emit := func(r ScenarioResult) {
		results = append(results, r)
		fmt.Fprintf(os.Stderr, "%-24s c=%-2d ok=%-6d rps=%7.1f p50=%6.2fms p99=%6.2fms st=%v %s\n",
			r.Name, r.Concurrency, r.OK, r.RPS, r.P50Ms, r.P99Ms, r.StatusMap, r.Notes)
	}

	emit(runLoad("stats-cached-c32", 32, dur, warm, func() (int, time.Duration, error) {
		c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/stats", nil)
		return c, d, e
	}))
	emit(runLoad("stats-raw-c32", 32, dur, warm, func() (int, time.Duration, error) {
		c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/stats/raw", nil)
		return c, d, e
	}))
	emit(runLoad("get-by-id-c32", 32, dur, warm, func() (int, time.Duration, error) {
		c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/1000", nil)
		return c, d, e
	}))
	emit(runLoad("keyset-c32", 32, dur, warm, func() (int, time.Duration, error) {
		c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?size=20", nil)
		return c, d, e
	}))
	emit(runLoad("post-create-c16", 16, dur, warm, func() (int, time.Duration, error) {
		c, _, d, e := doHTTP(client, "POST", *base+"/api/v1/tasks", postBody)
		return c, d, e
	}))
	emit(runLoad("search-offset-count-c24", 24, dur, warm, func() (int, time.Duration, error) {
		term := terms[rand.IntN(len(terms))]
		c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks?search="+term+"&size=20", nil)
		return c, d, e
	}))
	emit(runLoad("mix-realistic-c40", 40, 8*time.Second, warm, func() (int, time.Duration, error) {
		r := rand.IntN(100)
		switch {
		case r < 35:
			c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?size=20", nil)
			return c, d, e
		case r < 55:
			id := 100 + rand.IntN(45000)
			c, _, d, e := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", *base, id), nil)
			return c, d, e
		case r < 75:
			c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/stats", nil)
			return c, d, e
		case r < 85:
			term := terms[rand.IntN(len(terms))]
			c, _, d, e := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?search="+term+"&size=20", nil)
			return c, d, e
		case r < 95:
			c, _, d, e := doHTTP(client, "POST", *base+"/api/v1/tasks", postBody)
			return c, d, e
		default:
			id := 1000 + rand.IntN(40000)
			c, _, d, e := doHTTP(client, "PATCH", fmt.Sprintf("%s/api/v1/tasks/%d", *base, id), patchBody)
			return c, d, e
		}
	}))
	emit(runHotRowRace(client, *base, 1, 5, 50))

	enc := json.NewEncoder(os.Stdout)
	enc.SetIndent("", "  ")
	_ = enc.Encode(results)
}
