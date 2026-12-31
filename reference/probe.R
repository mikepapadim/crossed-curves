# Looks at what muhaz returns, from outside only.
.libPaths(c("reference/rlib", .libPaths()))
suppressMessages({library(survival); library(muhaz)})
set.seed(1)
n <- 300
e <- rweibull(n, 1, 40); cc <- rweibull(n, 3, 80)
t <- pmin(e, cc); d <- as.integer(e <= cc)
f <- muhaz(t, d)
str(unclass(f), vec.len = 8, digits.d = 7)
s <- sort(t); cat("time with ten at risk:", s[n - 9], s[n - 10], "\n")
cat("ratio steps of the bandwidth grid:", head(diff(f$pin$bw.grid)), "\n"); print(f$pin$bw.grid / f$pin$bw.pilot, digits = 6)
cat("local bandwidths:\n"); print(f$bw.loc, digits = 7)
suppressMessages(library(jsonlite))
fixed <- lapply(c(5, 15, 60), function(b) { g <- muhaz(t, d, bw.method = "g", bw.grid = b); list(b = b, x = g$est.grid, h = g$haz.est) })
dir.create("reference/build", showWarnings = FALSE)
write_json(list(t = t, d = d, max = f$pin$max.time, pilot = f$pin$bw.pilot, loc = f$bw.loc, sm = f$bw.loc.sm, est = f$haz.est,
  mse = f$msemin, bias = f$bias.min, var = f$var.min, fixed = fixed), "reference/build/probe.json", digits = NA, auto_unbox = TRUE)
