# Reference numbers from R: muhaz and bshazard as black boxes. Run from the root of the repository:
#   Rscript reference/make.R sets
#   Rscript reference/make.R study 1000 1 400     (patients per arm, first trial, last trial)
.libPaths(c("reference/rlib", .libPaths()))
suppressMessages({library(survival); library(muhaz); library(bshazard); library(jsonlite); library(parallel)})
dir.create("reference/build", showWarnings = FALSE); dir.create("src/test/resources", recursive = TRUE, showWarnings = FALSE)
args <- commandArgs(TRUE)
draw <- function(n, shape, scale) { # as survsim's simple.surv.sim with these parameters
  e <- rweibull(n, shape, scale); c <- rweibull(n, 3, 80)
  list(t = pmin(e, c), d = as.integer(e <= c))
}
full <- function(x) if (is.double(x)) sprintf("%.17g", x) else x # all digits: the last one can decide
quiet <- function(x) { sink("/dev/null"); on.exit(sink()); suppressWarnings(x) }
if (args[1] == "sets") {
  RNGkind("Mersenne-Twister"); set.seed(20261231)
  plan <- expand.grid(n = c(100, 300, 1000), shape = c(1, 0.7, 1.6), scale = c(40, 40 / 0.7), again = 1:2)
  sets <- lapply(seq_len(nrow(plan)), function(i) {
    s <- draw(plan$n[i], plan$shape[i], plan$scale[i]); m <- muhaz(s$t, s$d)
    b <- quiet(bshazard(Surv(t, d) ~ 1, data = data.frame(t = s$t, d = s$d), verbose = FALSE))
    lapply(list(n = plan$n[i], shape = plan$shape[i], t = s$t, d = s$d, max = m$pin$max.time, pilot = m$pin$bw.pilot, bandwidths = m$bw.loc,
         smoothed = m$bw.loc.sm, hazard = m$haz.est, btime = b$time, bhazard = b$hazard, blambda = b$lambda, bphi = b$phi), full)
  })
  write_json(sets, "src/test/resources/sets.json", digits = NA, auto_unbox = TRUE)
} else if (args[1] == "errors") { # mean absolute errors of muhaz by time and by number at risk, as in the study
  hw <- function(t, k, s) k / s * (t / s)^(k - 1); sw <- function(t, k, s) exp(-(t / s)^k)
  one <- function(k, mixed) {
    set.seed(5e6 + k); n <- 1000
    s <- if (mixed) { a <- draw(n / 2, 1.6, 40); b <- draw(n / 2, 3.5, 20); list(t = c(a$t, b$t), d = c(a$d, b$d)) } else draw(n, 1, 40)
    m <- muhaz(s$t, s$d); x <- m$est.grid[-1]; h <- m$haz.est[-1]
    true <- if (mixed) (sw(x, 1.6, 40) * hw(x, 1.6, 40) + sw(x, 3.5, 20) * hw(x, 3.5, 20)) / (sw(x, 1.6, 40) + sw(x, 3.5, 20)) else rep(1 / 40, 100)
    off <- cbind(abs(h - true), abs(h - true) / true); o <- sort(s$t)
    at <- o[n + 1 - c(1, seq(25, n, 25))] # when so many were at risk
    by <- function(bin, kind) { a <- aggregate(off, list(bin = bin), mean); data.frame(mixed, kind, a) }
    rbind(by(ceiling(x / 6) * 6, "time"), by(25 * (41 - findInterval(-x, -at, left.open = FALSE)), "risk0"), by(sapply(x, function(v) { r <- which(at >= v); if (length(r)) 25 * max(r) else NA }), "risk"))
  }
  r <- do.call(rbind, mclapply(1:2000, function(k) rbind(one(k, FALSE), one(k, TRUE)), mc.cores = 12))
  r <- r[r$kind != "risk0", ]
  a <- aggregate(cbind(V1, V2) ~ mixed + kind + bin, r, function(v) c(mean(v), sd(v) / sqrt(length(v)), length(v)))
  a <- data.frame(mixed = as.integer(a$mixed), kind = a$kind, upper = a$bin, mae = a$V1[, 1], se = a$V1[, 2], mape = 100 * a$V2[, 1], mapese = 100 * a$V2[, 2], trials = a$V1[, 3])
  write.csv(a[order(a$mixed, a$kind, a$upper), ], "src/test/resources/study/errors.csv", row.names = FALSE, quote = FALSE); print(head(a, 12))
} else if (args[1] == "fits") { # survreg on the first pairs
  p <- read.csv(gzfile("src/test/resources/pairs.csv.gz")); r <- do.call(rbind, lapply(1:50, function(k) {
    q <- p[p$trial == k, ]; f <- survreg(Surv(time, event) ~ arm, q); data.frame(shape = 1 / f$scale, scale = exp(coef(f)[[1]]), ratio = exp(-coef(f)[[2]] / f$scale)) }))
  write.csv(r, "src/test/resources/fits.csv", row.names = FALSE)
} else if (args[1] == "pairs") { # raw trials with the answer of muhaz, to compare trial by trial
  set.seed(77); n <- 300; con <- gzfile("src/test/resources/pairs.csv.gz", "w")
  writeLines("trial,arm,time,event,crossed", con)
  for (k in 1:400) {
    a <- draw(n, 1, 40); b <- draw(n, 1, 40 / 0.7); ma <- muhaz(a$t, a$d); mb <- muhaz(b$t, b$d)
    m <- max(ma$est.grid, mb$est.grid); at <- c(seq(0, m, 0.1), m)
    x <- any(approx(ma$est.grid, ma$haz.est, xout = at)$y <= approx(mb$est.grid, mb$haz.est, xout = at)$y, na.rm = TRUE)
    write.table(data.frame(k, rep(0:1, each = n), sprintf("%.17g", c(a$t, b$t)), c(a$d, b$d), as.integer(x)), con, sep = ",", row.names = FALSE, col.names = FALSE, quote = FALSE)
  }
  close(con)
} else {
  n <- as.integer(args[2]); trials <- as.integer(args[3]):as.integer(args[4])
  crossed <- function(x1, y1, x2, y2) { # the rule of approx_function.R
    m <- max(x1, x2); at <- c(seq(0, m, 0.1), m)
    d <- approx(x1, y1, xout = at)$y - approx(x2, y2, xout = at)$y <= 0
    c(any(d, na.rm = TRUE), mean(d, na.rm = TRUE))
  }
  one <- function(k) {
    set.seed(1e6 * n %/% 100 + k); a <- draw(n, 1, 40); b <- draw(n, 1, 40 / 0.7)
    t1 <- system.time({ma <- muhaz(a$t, a$d); mb <- muhaz(b$t, b$d)})[["elapsed"]]
    t2 <- system.time(quiet({ba <- bshazard(Surv(t, d) ~ 1, data = as.data.frame(a), verbose = FALSE); bb <- bshazard(Surv(t, d) ~ 1, data = as.data.frame(b), verbose = FALSE)}))[["elapsed"]]
    c(k, crossed(ma$est.grid, ma$haz.est, mb$est.grid, mb$haz.est), crossed(ba$time, ba$hazard, bb$time, bb$hazard), t1, t2,
      mean(abs(ma$haz.est - 1/40)), mean(abs(ba$hazard - 1/40)))
  }
  r <- do.call(rbind, mclapply(trials, one, mc.cores = 12, mc.preschedule = TRUE))
  colnames(r) <- c("trial", "muhaz", "muhaz_share", "bshazard", "bshazard_share", "muhaz_seconds", "bshazard_seconds", "muhaz_mae", "bshazard_mae")
  write.csv(r, sprintf("reference/build/study_%d_%d_%d.csv", n, min(trials), max(trials)), row.names = FALSE)
  print(colMeans(r[, -1]))
}
