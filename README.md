# Rio: Distributed Sync Engine
<p  align="center">
<img width="383" height="306" alt="bird" src="https://github.com/user-attachments/assets/d2bfd1c2-e3f2-414c-821c-6e4e075184fa" />
</p>
A Java 21 playground for a small CRDT sync engine. It started with the wire
format and append-only log, then grew a TCP relay that can handle clients
reconnecting in bursts without falling over.

## Try it

```bash
mvn package
java -jar target/demo-0.0.1-SNAPSHOT.jar --sync-port=9090 --health-port=9091
curl http://localhost:9091/health
```

`mvn test` runs the test suite. `./run-benchmarks.sh '.*Benchmark'` runs the
JMH suite if you want actual numbers on your machine.

## Structure

- `com.protocol` - framing, compression, CRDT codec, append-only log
- `com.models` - CRDTs, clocks, Merkle tree
- `com.sync` - virtual-thread relay, rate limits, backpressure, health endpoint
- `com.chaos` - scripted partitions, loss, latency and bandwidth limits
- `com.bench` - JMH benchmarks, including a 512 MiB heap burst test
