# Ask Crossed Curves from R. Start the app first; it answers only on this computer.
library(httr2)
server <- "http://localhost:8109/api"

ask <- function(path, body) request(server) |> req_url_path_append(path) |> body() |>
  req_error(body = function(answer) resp_body_json(answer)$problem) |>
  req_perform() |> resp_body_json(simplifyVector = TRUE)

# 1. Plan a trial: how often do the smoothed hazards cross, although the hazard ratio is always 0.7?
plan <- ask("simulate", \(r) req_body_json(r, list(patients = 300, hazardRatio = 0.7, trials = 10000, seed = 1)))
cat(sprintf("Crossing rate %.1f %% (%.1f to %.1f)\n", 100 * plan$rate, 100 * plan$low, 100 * plan$high))
print(head(plan$trusted)) # the rate, if the curves are read only while so many are at risk

# 2. Check a trial: a data frame with the columns time, event and arm
trial <- read.csv(if (file.exists("examples/trial.csv")) "examples/trial.csv" else "trial.csv")
table <- paste(capture.output(write.csv(trial, row.names = FALSE)), collapse = "\n")
mine <- ask("trial?control=control", \(r) req_body_raw(r, table, "text/csv"))
settings <- Filter(Negate(is.null), mine$settings)
settings$trials <- 10000
like <- ask("simulate", \(r) req_body_json(r, settings))
cat(sprintf("The treated hazard is at or above control for %.0f %% of the time. By chance, %.1f %% of the trials cross as strongly.\n",
            100 * mine$share, 100 * like$asStrong / like$trials))

# 3. The curves, to plot them yourself
matplot(like$control$time, cbind(like$control$middle, like$treated$middle), type = "l", lty = 1, xlab = "Time", ylab = "Hazard")
