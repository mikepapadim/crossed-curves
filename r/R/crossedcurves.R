server <- function() getOption("crossedcurves.server", "http://localhost:8109")

ask <- function(path, body, simplify = TRUE) {
  r <- httr2::request(server())
  r <- body(httr2::req_url_path_append(r, "api", path))
  r <- httr2::req_error(r, body = function(answer) tryCatch(httr2::resp_body_json(answer)$problem, error = function(e) NULL))
  answer <- tryCatch(httr2::req_perform(r), httr2_failure = function(e)
    stop("Crossed Curves does not answer at ", server(), ". Start it with cc_start().", call. = FALSE))
  httr2::resp_body_json(answer, simplifyVector = simplify)
}

ready <- function() tryCatch(isTRUE(ask("status", identity)$ready), error = function(e) FALSE)

cc_start <- function(wait = 300) {
  if (ready()) return(invisible(TRUE))
  if (!nzchar(Sys.which("jbang"))) stop("This needs JBang, see https://www.jbang.dev/download. Or start Crossed Curves with Docker.", call. = FALSE)
  port <- sub(".*:([0-9]+)/?$", "\\1", server())
  log <- tempfile("crossed-curves-", fileext = ".log")
  message("Starting Crossed Curves; the first time it downloads what it needs. Log: ", log)
  Sys.setenv(PORT = port)
  on.exit(Sys.unsetenv("PORT"))
  system2("jbang", "crossed@mikepapadim", stdout = log, stderr = log, wait = FALSE)
  end <- Sys.time() + wait
  while (!ready()) {
    if (Sys.time() > end) stop("It did not start within ", wait, " seconds. See ", log, call. = FALSE)
    Sys.sleep(0.5)
  }
  invisible(TRUE)
}

settings <- function(...) {
  s <- list(...)
  s <- s[!vapply(s, is.null, TRUE)]
  for (several in intersect(c("starts", "hazards"), names(s))) s[[several]] <- as.list(s[[several]])
  s
}

cc_plan <- function(patients = 300, hazardRatio = 0.7, ..., smoother = c("muhaz", "bshazard"), trials = 10000, seed = 1) {
  s <- settings(patients = patients, hazardRatio = hazardRatio, ..., smoother = match.arg(smoother), trials = trials, seed = seed)
  structure(ask("simulate", function(r) httr2::req_body_json(r, s)), class = "cc_plan")
}

cc_power <- function(patients = 300, hazardRatio = 0.7, ..., trials = 10000, seed = 1) {
  s <- settings(patients = patients, hazardRatio = hazardRatio, ..., trials = trials, seed = seed)
  as.data.frame(ask("power", function(r) httr2::req_body_json(r, s)))
}

cc_sweep <- function(over = c("patients", "hazardRatio", "followUp", "censoringScale", "shape", "second", "changeAt"), values = NULL,
                     from = NULL, to = NULL, steps = 5, tests = FALSE, ..., smoother = c("muhaz", "bshazard"), trials = 2000, seed = 1) {
  over <- match.arg(over)
  s <- settings(..., smoother = match.arg(smoother), trials = trials, seed = seed)
  query <- list(over = over, tests = if (isTRUE(tests)) "true" else "false")
  if (!is.null(values)) query$values <- paste(values, collapse = ",")
  else if (!is.null(from) && !is.null(to)) query <- c(query, list(from = from, to = to, steps = steps))
  else stop("Give values, or from and to.", call. = FALSE)
  swept <- ask("sweep", function(r) httr2::req_body_json(do.call(httr2::req_url_query, c(list(r), query)), s))
  points <- swept$points
  names(points)[names(points) == "value"] <- over
  structure(points, over = over, device = swept$device, seconds = swept$seconds)
}

cc_check <- function(data, control = NULL, treated = NULL, endpoint = NULL, smoother = c("muhaz", "bshazard"),
                     hazards = c("weibull", "steps"), trials = 10000, seed = 1) {
  lines <- utils::capture.output(utils::write.csv(data, row.names = FALSE))
  smoother <- match.arg(smoother)
  hazards <- match.arg(hazards)
  mine <- ask("trial", function(r) httr2::req_body_raw(httr2::req_url_query(r, control = control, treated = treated, endpoint = endpoint, smoother = smoother, hazards = hazards), paste(lines, collapse = "\n"), "text/csv"))
  s <- do.call(settings, mine$settings)
  s$trials <- trials
  s$seed <- seed
  like <- ask("simulate", function(r) httr2::req_body_json(r, s))
  structure(list(trial = mine, simulated = like, share = like$asStrong / like$trials), class = "cc_check")
}

percent <- function(x, digits = 1) paste0(formatC(100 * x, format = "f", digits = digits), " %")

print.cc_plan <- function(x, ...) {
  cat("The smoothed hazards cross in ", percent(x$rate), " of ", x$trials, " simulated trials (95 % interval ", percent(x$low), " to ", percent(x$high), ")\n", sep = "")
  some <- x$trusted[x$trusted$atRisk %in% c(25, 50, 100, 200), ]
  if (nrow(some)) cat(paste0("  while at least ", some$atRisk, " are at risk in both arms: ", percent(some$rate), "\n"), sep = "")
  invisible(x)
}

print.cc_check <- function(x, ...) {
  t <- x$trial; c <- t$classic
  cat(t$note, "\n", t$arms[1], ": ", t$patients[1], " patients, ", t$events[1], " events. ", t$arms[2], ": ", t$patients[2], " patients, ", t$events[2], " events.\n", sep = "")
  if (!t$crossed || t$strength == 0) cat("The smoothed hazards do not cross, or hardly.\n")
  else cat("The smoothed hazards cross. Of ", x$simulated$trials, " simulated trials with one hazard ratio, ", percent(x$share), " cross at least as strongly: ",
           if (x$share >= 0.2) "common" else if (x$share >= 0.05) "not unusual" else "uncommon", ".\n", sep = "")
  cat("Cox hazard ratio ", format(c$ratio, digits = 3), " (", format(c$low, digits = 3), " to ", format(c$high, digits = 3), "), log-rank p = ", format.pval(c$logRank, digits = 2),
      ", test of proportional hazards p = ", format.pval(c$proportional, digits = 2), "\nThis does not prove that the hazards are proportional, or that they are not.\n", sep = "")
  invisible(x)
}

COLORS <- c("#2a78d6", "#eb6834")

bands <- function(x, middle, arms, main) {
  top <- c(x$control$high, x$treated$high)
  graphics::plot(NULL, xlim = range(x$control$time), ylim = c(0, stats_quantile(top)), xlab = "Time", ylab = "Hazard", main = main, las = 1)
  for (i in 1:2) {
    b <- x[[c("control", "treated")[i]]]
    inside <- !is.na(b$high)
    graphics::polygon(c(b$time[inside], rev(b$time[inside])), c(b$high[inside], rev(b$low[inside])), border = NA, col = grDevices::adjustcolor(COLORS[i], 0.17))
    if (middle) graphics::lines(b$time[inside], b$middle[inside], col = COLORS[i], lwd = 2)
    graphics::lines(b$time, b$truth, col = COLORS[i], lty = 2)
  }
  graphics::legend("topleft", arms, col = COLORS, lwd = 2, bty = "n")
}

stats_quantile <- function(v) { v <- sort(v[!is.na(v)]); 1.05 * v[ceiling(0.985 * length(v))] }

plot.cc_plan <- function(x, main = "Nine in ten simulated trials, and the true hazards", ...) bands(x, TRUE, c("Control", "Treated"), main)

plot.cc_check <- function(x, main = "The trial, and nine in ten simulated ones with one hazard ratio", ...) {
  bands(x$simulated, FALSE, x$trial$arms, main)
  for (i in 1:2) { # one row for each arm
    h <- x$trial$hazards[i, ]
    graphics::lines(seq(0, x$trial$ends[i], length.out = length(h)), h, col = COLORS[i], lwd = 2.5)
  }
}
