\name{crossedcurves}
\alias{cc_start}
\alias{cc_check}
\alias{cc_plan}
\alias{cc_power}
\alias{cc_sweep}
\title{Do smoothed hazards cross by chance?}
\description{
\code{cc_check} compares a trial with simulated ones that have one hazard ratio. \code{cc_plan} simulates a planned trial and counts how
often the smoothed hazards cross. \code{cc_power} counts what the log-rank test, the restricted mean time and the test of proportional hazards
would find. \code{cc_sweep} runs the same trials at several settings of one assumption, to see how much it matters.
\code{cc_start} starts the program, if it does not run yet; that needs JBang.
}
\usage{
cc_start(wait = 300)
cc_check(data, control = NULL, treated = NULL, endpoint = NULL,
  smoother = c("muhaz", "bshazard"), hazards = c("weibull", "steps"),
  trials = 10000, seed = 1)
cc_plan(patients = 300, hazardRatio = 0.7, ...,
  smoother = c("muhaz", "bshazard"), trials = 10000, seed = 1)
cc_power(patients = 300, hazardRatio = 0.7, ..., trials = 10000, seed = 1)
cc_sweep(over = c("patients", "hazardRatio", "followUp", "censoringScale",
  "shape", "second", "changeAt"), values = NULL, from = NULL, to = NULL, steps = 5,
  tests = FALSE, ..., smoother = c("muhaz", "bshazard"), trials = 2000, seed = 1)
}
\arguments{
\item{data}{a data frame with the columns time, event (1 or 0) and arm, or an ADTTE data set (AVAL, CNSR, TRT01P, PARAMCD)}
\item{control, treated, endpoint}{which arms and which endpoint to use, if there are several}
\item{smoother}{the package whose method is followed}
\item{hazards}{of the simulated trials: a Weibull shape, or steps, which assume no shape; both are fitted to the trial}
\item{trials, seed}{number of simulated trials, and the seed: the same seed gives the same trials}
\item{patients, hazardRatio}{patients in each arm, and the hazard ratio}
\item{...}{other settings: treatedPatients, shape, scale, censoringShape, censoringScale, followUp, earlyRatio and changeAt for a ratio that changes,
starts and hazards for hazards in steps. The page /openapi of the program describes them.}
\item{over}{which assumption to change}
\item{values}{the settings to try, at most 12; or give \code{from} and \code{to} and how many \code{steps}}
\item{from, to, steps}{an evenly spaced range of settings, if \code{values} is not given}
\item{tests}{also run the log-rank test and the test of proportional hazards at each setting, on the CPU}
\item{wait}{seconds to wait for the start}
}
\value{Lists with all numbers of the answer. Those of \code{cc_check} and \code{cc_plan} can be printed and plotted; \code{cc_power} gives a data frame with one row, and \code{cc_sweep} one row per setting, with the crossing rate and its 95 \% interval.}
\details{The program runs on this computer, and the data do not leave it. Its address is the option \code{crossedcurves.server}, http://localhost:8109 if not set.
For research and exploration, not a validated system for regulatory submissions or medical decisions.}
\examples{
\dontrun{
cc_start()
cc_plan(patients = 300, hazardRatio = 0.7)
cc_power(patients = 300, earlyRatio = 1, changeAt = 12, hazardRatio = 0.6)
cc_sweep("hazardRatio", values = c(1, 0.8, 0.6), tests = TRUE, patients = 300)
mine <- cc_check(read.csv("trial.csv"))
mine
plot(mine)
}
}
