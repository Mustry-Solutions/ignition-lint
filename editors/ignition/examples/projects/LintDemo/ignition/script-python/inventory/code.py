"""
inventory
Stock levels for the demo line. Every function has a lint finding on purpose.
"""
import os


def level(tagPath):
	value = system.tag.readBlocking([tagPath])[0].value
	return value


def reorderPoint(item):
	try:
		return lookupMinimum(item)
	except:
		return 0


def summary(rows):
	return system.dataset.toDataSet(["item", "qty"], rows)


def isEmpty(qty):
	return qty is 0
