"""Subset of highspy used by the two upstream calculators, via HiGHS 1.16.1 C API."""
import ctypes as ct
import os
from time import monotonic
from types import SimpleNamespace

import numpy as np

HighsModelStatus = SimpleNamespace(kOptimal=7, kInfeasible=8, kUnbounded=10)
HighsVarType = SimpleNamespace(kInteger=1)
SolutionStatus = SimpleNamespace(kSolutionStatusFeasible=2)
kHighsInf = float("inf")

_lib = ct.CDLL(os.environ.get("ADVISOR_HIGHS_LIB", "libhighs.so"))
_I, _D, _P, _S = ct.c_int, ct.c_double, ct.c_void_p, ct.c_char_p
_indices = np.ctypeslib.ndpointer(dtype=np.int32, ndim=1, flags="C_CONTIGUOUS")
_values = np.ctypeslib.ndpointer(dtype=np.float64, ndim=1, flags="C_CONTIGUOUS")


def _bind(name, result, *args):
    fn = getattr(_lib, "Highs_" + name)
    fn.restype = result
    fn.argtypes = args
    return fn


_create = _bind("create", _P)
_destroy = _bind("destroy", None, _P)
_status = _bind("getModelStatus", _I, _P)
_objective = _bind("getObjectiveValue", _D, _P)
_count = _bind("getNumCol", _I, _P)
_operations = {
    "passMip": (_I, _I, _I, _I, _I, _D, _values, _values, _values, _values, _values,
                _indices, _indices, _values, _indices),
    "addRow": (_D, _D, _I, _indices, _values),
    "addCol": (_D, _D, _D, _I, _indices, _values),
    "addVars": (_I, _values, _values),
    "changeColBounds": (_I, _D, _D),
    "changeColCost": (_I, _D),
    "changeColIntegrality": (_I, _I),
    "changeColsCostBySet": (_I, _indices, _values),
    "changeColsBoundsBySet": (_I, _indices, _values, _values),
    "changeObjectiveSense": (_I,),
    "setBoolOptionValue": (_S, _I),
    "setIntOptionValue": (_S, _I),
    "setDoubleOptionValue": (_S, _D),
    "getIntInfoValue": (_S, ct.POINTER(_I)),
    "getSolution": (_values, _P, _P, _P),
    "run": (),
}
_calls = {name: _bind(name, _I, _P, *args) for name, args in _operations.items()}


def _array(data, count, dtype=np.float64):
    arr = np.ascontiguousarray(data, dtype=dtype)
    if arr.shape != (count,):
        raise ValueError("Invalid HiGHS array length")
    return arr


class Highs:
    def __init__(self):
        self.handle = _create()
        self.batch = None
        if not self.handle:
            raise MemoryError("Highs_create failed")

    def __del__(self):
        if getattr(self, "handle", None):
            _destroy(self.handle)

    def _call(self, name, *args):
        result = _calls[name](self.handle, *args)
        if result < 0:
            raise RuntimeError(f"HiGHS failed: {name}")
        return result

    def setOptionValue(self, key, value):
        if key == "time_limit" and self.batch is not None:
            start = monotonic()
            self._flush()
            value = max(0.0, value - (monotonic() - start))
        kind = "Bool" if isinstance(value, bool) else "Int" if isinstance(value, int) else "Double"
        return self._call(f"set{kind}OptionValue", key.encode(), value)

    def _flush(self):
        if self.batch is None:
            return
        b = self.batch
        n, m, count = len(b.cost), len(b.lo), len(b.cols)
        # HiGHS row-wise format, minimization, zero offset. Keep row/column
        # order and every coefficient identical to the scalar highspy calls.
        self._call("passMip", n, m, count, 2, 1, 0.0,
                   _array(b.cost, n), _array(b.lower, n), _array(b.upper, n),
                   _array(b.lo, m), _array(b.hi, m), _array(b.starts, m, np.int32),
                   _array(b.cols, count, np.int32), _array(b.values, count),
                   _array(b.kinds, n, np.int32))
        self.batch = None

    def addRow(self, low, high, n, cols, coeff):
        b = self.batch
        if b is not None:
            if n != len(cols) or n != len(coeff):
                raise ValueError("Invalid HiGHS row")
            b.lo.append(low)
            b.hi.append(high)
            b.starts.append(len(b.cols))
            b.cols.extend(cols)
            b.values.extend(coeff)
            return 0
        return self._call("addRow", low, high, n, _array(cols, n, np.int32), _array(coeff, n))

    def addCol(self, cost, low, high, n, rows, coeff):
        # calculator_groups builds an entire MIP with empty columns followed
        # by sparse rows. Avoid thousands of Python → native transitions.
        if not n and (self.batch is not None or _count(self.handle) == 0):
            if self.batch is None:
                self.batch = SimpleNamespace(cost=[], lower=[], upper=[], kinds=[],
                                             lo=[], hi=[], starts=[], cols=[], values=[])
            self.batch.cost.append(cost)
            self.batch.lower.append(low)
            self.batch.upper.append(high)
            self.batch.kinds.append(0)
            return 0
        self._flush()
        return self._call("addCol", cost, low, high, n, _array(rows, n, np.int32), _array(coeff, n))

    def addVars(self, n, low, high):
        self._flush()
        return self._call("addVars", n, _array(low, n), _array(high, n))

    def changeColBounds(self, col, low, high):
        if self.batch is not None:
            self.batch.lower[col], self.batch.upper[col] = low, high
            return 0
        return self._call("changeColBounds", col, low, high)

    def changeColCost(self, col, cost):
        if self.batch is not None:
            self.batch.cost[col] = cost
            return 0
        return self._call("changeColCost", col, cost)

    def changeColIntegrality(self, col, kind):
        if self.batch is not None:
            self.batch.kinds[col] = kind
            return 0
        return self._call("changeColIntegrality", col, kind)

    def changeColsBounds(self, n, cols, low, high):
        self._flush()
        return self._call("changeColsBoundsBySet", n, _array(cols, n, np.int32), _array(low, n), _array(high, n))

    def changeColsCost(self, n, cols, costs):
        self._flush()
        return self._call("changeColsCostBySet", n, _array(cols, n, np.int32), _array(costs, n))

    def setMaximize(self):
        self._flush()
        return self._call("changeObjectiveSense", -1)

    def run(self):
        self._flush()
        return self._call("run")

    def getModelStatus(self):
        return _status(self.handle)

    def getObjectiveValue(self):
        return _objective(self.handle)

    def getNumCol(self):
        if self.batch is not None:
            return len(self.batch.cost)
        return _count(self.handle)

    def getInfo(self):
        status = _I()
        self._call("getIntInfoValue", b"primal_solution_status", ct.byref(status))
        return SimpleNamespace(primal_solution_status=status.value)

    def getSolution(self):
        # highspy returns an invalid solution on timeout. The C API instead
        # signals an error when asked to copy a nonexistent primal solution.
        if self.getInfo().primal_solution_status == 0:
            return SimpleNamespace(col_value=[], value_valid=False)
        values = np.empty(self.getNumCol())
        self._call("getSolution", values, None, None, None)
        return SimpleNamespace(col_value=values, value_valid=True)
