\name{crossedcurves}
\alias{cc_start}
\alias{cc_check}
\alias{cc_plan}
\alias{cc_power}
\title{Do smoothed hazards cross by chance?}
\description{
\code{cc_check} compares a trial with simulated ones that have one hazard ratio. \code{cc_plan} simulates a planned trial and counts how
often the smoothed hazards cross. \code{cc_power} counts what the log-rank test, the restricted mean time and the test of proportional hazards
would find. \code{cc_start} starts the program, if it does not run yet; that needs JBang.
}
\usage{
cc_start(wait = 300)
cc_check(data, control = NULL, treated = NULL, endpoint = NULL,
  smoother = c("muhaz", "bshazard"), hazards = c("weibull", "steps"),
  trials = 10000, seed = 1)
cc_plan(patients = 300, hazardRatio = 0.7, ...,
  smoother = c("muhaz", "bshazard"), trials = 10000, seed = 1)
cc_power(patients = 300, hazardRatio = 0.7, ..., trials = 10000, seed = 1)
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
\item{wait}{seconds to wait for the start}
}
\value{Lists with all numbers of the answer. Those of \code{cc_check} and \code{cc_plan} can be printed and plotted; \code{cc_power} gives a data frame with one row.}
\details{The program runs on this computer, and the data do not leave it. Its address is the option \code{crossedcurves.server}, http://localhost:8109 if not set.
For research and exploration, not a validated system for regulatory submissions or medical decisions.}
\examples{
\dontrun{
cc_start()
cc_plan(patients = 300, hazardRatio = 0.7)
cc_power(patients = 300, earlyRatio = 1, changeAt = 12, hazardRatio = 0.6)
mine <- cc_check(read.csv("trial.csv"))
mine
plot(mine)
}
}
