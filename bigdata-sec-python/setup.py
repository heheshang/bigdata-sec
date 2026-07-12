from setuptools import setup, find_packages

setup(
    name="bigdata-sec-python",
    version="1.0.0.dev0",
    packages=find_packages(),
    install_requires=[
        "python-dotenv>=1.0.0",
    ],
    extras_require={
        "langgraph": [
            "langgraph>=1.2.0",
            "langchain-openai>=0.3.0",
        ],
    },
    python_requires=">=3.9",
)
