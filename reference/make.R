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
