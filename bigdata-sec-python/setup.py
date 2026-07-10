from setuptools import setup, find_packages

setup(
    name="bigdata-sec-python",
    version="1.0.0-SNAPSHOT",
    packages=find_packages(),
    install_requires=[
        "anthropic>=0.30.0",
    ],
    python_requires=">=3.9",
)