#!/usr/bin/env python3
"""Run S1's custom.py suite with the m4 rule (3-letter answers need SCOWL <= 35)."""
import os, runpy, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patched
patched.load(patched.spec(sys.argv[1] if len(sys.argv) > 1 else "glue35"))
sys.argv = ["custom.py", "20"]
runpy.run_path(os.path.join(patched.FP, "custom.py"), run_name="__main__")
