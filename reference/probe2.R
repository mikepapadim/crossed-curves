# muhaz with two nearly equal bandwidths: known bandwidth at every point.
.libPaths(c("reference/rlib", .libPaths()))
suppressMessages({library(survival); library(muhaz); library(jsonlite)})
set.seed(2); out <- list()
for (late in 0:1) for (b in c(12.3, 31.7, 55.1)) for (P in c(2.9, 9.7)) {
  t <- c(sort(runif(40, 1, 60)), seq(61, 75, length.out = 12)); d <- c(rbinom(40, 1, .7), rep(late, 12)); d[41] <- 0
  f <- muhaz(t, d, bw.grid = c(b, b), bw.pilot = P, bw.method = "local")
  out[[length(out) + 1]] <- list(late = late, b = b, P = P, t = t, d = d, max = f$pin$max.time, bias = f$bias.min, var = f$var.min, loc = f$bw.loc, pilot = f$pin$bw.pilot)
}
write_json(out, "reference/build/probe2.json", digits = NA, auto_unbox = TRUE)
