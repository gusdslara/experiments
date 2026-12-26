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
	Name        string         `json:"name"`
	Concurrency int            `json:"concurrency"`
	DurationSec float64        `json:"duration_sec"`
	TotalReqs   int64          `json:"total_reqs"`
	OK          int64          `json:"ok"`
	StatusMap   map[int]int64  `json:"status_map"`
	NetErrors   int64          `json:"net_errors"`
	RPS         float64        `json:"rps"`
	AvgMs       float64        `json:"avg_ms"`
	P50Ms       float64        `json:"p50_ms"`
	P95Ms       float64        `json:"p95_ms"`
	P99Ms       float64        `json:"p99_ms"`
	MaxMs       float64        `json:"max_ms"`
	Notes       string         `json:"notes,omitempty"`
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

func runLoad(name string, conc int, dur, warm time.Duration, fn func(worker int) (int, time.Duration, error)) ScenarioResult {
	if warm > 0 {
		stop := time.Now().Add(warm)
		var wg sync.WaitGroup
		w := min(conc, 8)
		wg.Add(w)
		for i := range w {
			go func(id int) {
				defer wg.Done()
				for time.Now().Before(stop) {
					_, _, _ = fn(id)
				}
			}(i)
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
	for i := range conc {
		go func(id int) {
			defer wg.Done()
			localLat := make([]float64, 0, 256)
			localStatus := make(map[int]int64)
			for time.Now().Before(deadline) {
				code, d, err := fn(id)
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
		}(i)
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

type KeysetResp struct {
	NextCursorCreatedAt string `json:"nextCursorCreatedAt"`
	NextCursorId        int64  `json:"nextCursorId"`
	HasMore             bool   `json:"hasMore"`
}

type TaskResp struct {
	ID      int64  `json:"id"`
	Title   string `json:"title"`
	Version int64  `json:"version"`
}

func runHotRowRace(client *http.Client, base string, targetID int64, waves, conc int) ScenarioResult {
	// Fetch initial version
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
				body := []byte(fmt.Sprintf(`{"title":"Edicao wave %d user %d"}`, w, user))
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
	notes := fmt.Sprintf("version %d -> %d (esperado +%d se sem conflito, real +%d); final_title=%q",
		before.Version, after.Version, okCount, after.Version-before.Version, after.Title)
	return ScenarioResult{
		Name:        "saas-hot-row-race-50u",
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
		Notes:       notes,
	}
}

func runStaleClientOverwriteTest(client *http.Client, base string, targetID int64) ScenarioResult {
	// Simula Alice e Bob abrindo a mesma tela ao mesmo tempo, depois salvando em momentos diferentes
	cA, dataA, _, _ := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), nil)
	cB, dataB, _, _ := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), nil)
	var a, b TaskResp
	_ = json.Unmarshal(dataA, &a)
	_ = json.Unmarshal(dataB, &b)

	// Alice salva primeiro
	pA, _, dA, _ := doHTTP(client, "PATCH", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID),
		[]byte(`{"title":"Nome alterado pela Alice"}`))
	// Bob salva 200ms depois (com a tela antiga carregada em b.Version)
	time.Sleep(200 * time.Millisecond)
	pB, _, dB, _ := doHTTP(client, "PATCH", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID),
		[]byte(`{"title":"Nome alterado pelo Bob"}`))

	_, finalData, _, _ := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", base, targetID), nil)
	var fin TaskResp
	_ = json.Unmarshal(finalData, &fin)

	statusMap := map[int]int64{}
	statusMap[pA]++
	statusMap[pB]++
	notes := fmt.Sprintf("GET Alice=%d(v%d), GET Bob=%d(v%d) -> PATCH Alice=%d, PATCH Bob=%d -> final=%q (v%d) | LOST_UPDATE=%v",
		cA, a.Version, cB, b.Version, pA, pB, fin.Title, fin.Version, pB == 200)
	return ScenarioResult{
		Name:        "saas-stale-tab-overwrite",
		Concurrency: 2,
		DurationSec: (dA + dB).Seconds(),
		TotalReqs:   2,
		OK:          statusMap[200],
		StatusMap:   statusMap,
		Notes:       notes,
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

	results := make([]ScenarioResult, 0, 10)
	logResult := func(r ScenarioResult) {
		results = append(results, r)
		fmt.Fprintf(os.Stderr, "%-26s c=%-2d ok=%-6d total=%-6d rps=%7.1f p50=%6.2fms p95=%6.2fms p99=%6.2fms statuses=%v %s\n",
			r.Name, r.Concurrency, r.OK, r.TotalReqs, r.RPS, r.P50Ms, r.P95Ms, r.P99Ms, r.StatusMap, r.Notes)
	}

	// 1. Feed fundo com OFFSET 20000 (pagina 1000)
	logResult(runLoad("saas-offset-deep-p1000", 24, 6*time.Second, 2*time.Second, func(_ int) (int, time.Duration, error) {
		code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks?page=1000&size=20", nil)
		return code, d, err
	}))

	// 2. Scroll realista encadeado com KEYSET (5 paginas seguidas = 100 conversas)
	logResult(runLoad("saas-keyset-5page-scroll", 24, 6*time.Second, 2*time.Second, func(_ int) (int, time.Duration, error) {
		url := *base + "/api/v1/tasks/keyset?size=20"
		var totalD time.Duration
		lastCode := 200
		for range 5 {
			code, body, d, err := doHTTP(client, "GET", url, nil)
			totalD += d
			if err != nil {
				return 0, totalD, err
			}
			lastCode = code
			if code != 200 {
				return code, totalD, nil
			}
			var kr KeysetResp
			if err := json.Unmarshal(body, &kr); err != nil || !kr.HasMore {
				break
			}
			url = fmt.Sprintf("%s/api/v1/tasks/keyset?size=20&cursorCreatedAt=%s&cursorId=%d",
				*base, kr.NextCursorCreatedAt, kr.NextCursorId)
		}
		return lastCode, totalD, nil
	}))

	// 3. Busca textual de conversas via keyset (com indice GIN pg_trgm)
	terms := []string{"quarkus", "svelte", "mutiny", "benchmark", "4200"}
	logResult(runLoad("saas-search-keyset", 24, 6*time.Second, 2*time.Second, func(w int) (int, time.Duration, error) {
		term := terms[rand.IntN(len(terms))]
		code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?search="+term+"&size=20", nil)
		return code, d, err
	}))

	// 4. Busca textual com OFFSET + COUNT(*)
	logResult(runLoad("saas-search-offset-count", 24, 6*time.Second, 2*time.Second, func(w int) (int, time.Duration, error) {
		term := terms[rand.IntN(len(terms))]
		code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks?search="+term+"&size=20", nil)
		return code, d, err
	}))

	// 5. Workload misto real de SaaS (c=40, 10s)
	// 35% keyset feed | 20% get by id | 20% stats cached | 10% search | 10% POST | 5% PATCH
	postBody := []byte(`{"title":"Nova conversa SaaS","description":"Payload realista de atendimento","priority":"HIGH"}`)
	patchBody := []byte(`{"done":true,"priority":"MEDIUM"}`)
	logResult(runLoad("saas-mix-realistic-c40", 40, 10*time.Second, 2*time.Second, func(_ int) (int, time.Duration, error) {
		r := rand.IntN(100)
		switch {
		case r < 35:
			code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?size=20", nil)
			return code, d, err
		case r < 55:
			id := 100 + rand.IntN(45000)
			code, _, d, err := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", *base, id), nil)
			return code, d, err
		case r < 75:
			code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks/stats", nil)
			return code, d, err
		case r < 85:
			term := terms[rand.IntN(len(terms))]
			code, _, d, err := doHTTP(client, "GET", *base+"/api/v1/tasks/keyset?search="+term+"&size=20", nil)
			return code, d, err
		case r < 95:
			code, _, d, err := doHTTP(client, "POST", *base+"/api/v1/tasks", postBody)
			return code, d, err
		default:
			id := 1000 + rand.IntN(40000)
			code, _, d, err := doHTTP(client, "PATCH", fmt.Sprintf("%s/api/v1/tasks/%d", *base, id), patchBody)
			return code, d, err
		}
	}))

	// 6. Rajada de cadastro + leitura imediata (onboarding / criar e abrir conversa)
	logResult(runLoad("saas-signup-then-read-c32", 32, 6*time.Second, 1*time.Second, func(_ int) (int, time.Duration, error) {
		code1, body, d1, err := doHTTP(client, "POST", *base+"/api/v1/tasks", postBody)
		if err != nil || code1 != 201 {
			return code1, d1, err
		}
		var created TaskResp
		_ = json.Unmarshal(body, &created)
		code2, _, d2, err := doHTTP(client, "GET", fmt.Sprintf("%s/api/v1/tasks/%d", *base, created.ID), nil)
		return code2, d1 + d2, err
	}))

	// 7. Race condition real: 50 usuarios editando o MESMO registro (id=1) ao mesmo tempo (5 ondas = 250 PATCHes)
	logResult(runHotRowRace(client, *base, 1, 5, 50))

	// 8. Lost update humano: Alice e Bob abrem id=2, Alice salva, 200ms depois Bob salva com tela antiga
	logResult(runStaleClientOverwriteTest(client, *base, 2))

	enc := json.NewEncoder(os.Stdout)
	enc.SetIndent("", "  ")
	_ = enc.Encode(results)
}
