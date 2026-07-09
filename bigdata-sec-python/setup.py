from setuptools import setup, find_packages

setup(
    name="bigdata-sec-python",
    version="1.0.0-SNAPSHOT",
    packages=find_packages(),
    install_requires=[
        "pandas>=2.0.0",
        "numpy>=1.24.0",
        "scikit-learn>=1.3.0",
        "pyyaml>=6.0",
    ],
    python_requires=">=3.9",
)